package com.chatsystem.user.controller.contacts;

import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.desktop.async.LoadFailure;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.async.ViewLoadStatus;
import com.chatsystem.desktop.skeleton.ContactListSkeleton;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.service.ContactItem;
import com.chatsystem.user.service.UserRelationshipService;
import javafx.application.Platform;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.animation.KeyFrame;
import javafx.util.Duration;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.control.ConversationAvatar;
import com.chatsystem.user.mock.MockContacts;
import com.chatsystem.user.service.ContactItem.Relationship;
import com.chatsystem.user.navigation.UserViewInputs;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.beans.binding.Bindings;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.StageStyle;
import org.kordamp.ikonli.javafx.FontIcon;

/** Live relationship screen; the existing offline preview remains available without an auth service. */
public final class ContactsController implements ViewController {
    private enum Tab {
        ALL("Tất cả bạn bè", "Lọc bạn bè theo tên", "bạn bè", "Chưa có bạn bè",
                "fth-users", "Lời mời đã chấp nhận sẽ hiển thị tại đây"),
        ONLINE("Đang online", "Lọc bạn bè theo tên", "bạn bè online", "Không có bạn bè đang online",
                "fth-activity", "Chỉ hiển thị bạn bè đang trực tuyến"),
        REQUESTS("Lời mời kết bạn", "Lọc lời mời theo tên", "lời mời", "Không có lời mời đang chờ",
                "fth-user-plus", "Các lời mời kết bạn mới sẽ xuất hiện tại đây"),
        SEARCH("Tìm người dùng", "Tìm theo họ tên hoặc tên đăng nhập", "kết quả", "Nhập tên để tìm người dùng",
                "fth-search", "Tìm kiếm theo họ tên đầy đủ hoặc @username"),
        BLOCKED("Đã chặn", "", "tài khoản", "Chưa chặn tài khoản nào",
                "fth-slash", "Các tài khoản bị chặn sẽ xuất hiện tại đây");

        private final String title;
        private final String prompt;
        private final String countUnit;
        private final String emptyText;
        private final String emptyIcon;
        private final String emptyHint;

        Tab(String title, String prompt, String countUnit, String emptyText,
                String emptyIcon, String emptyHint) {
            this.title = title;
            this.prompt = prompt;
            this.countUnit = countUnit;
            this.emptyText = emptyText;
            this.emptyIcon = emptyIcon;
            this.emptyHint = emptyHint;
        }
    }

    private enum ContactAction {
        UNFRIEND("Hủy kết bạn", "Hủy kết bạn với %s?", "Tin nhắn và nhóm chung vẫn được giữ nguyên.",
                Relationship.NONE, "Đã hủy kết bạn", true),
        BLOCK("Chặn", "Chặn %s?",
                "Tình bạn và lời mời đang chờ sẽ bị hủy. Hai bên không thể gửi tin nhắn riêng hoặc lời mời mới.",
                Relationship.BLOCKED, "Đã chặn", true),
        UNBLOCK("Bỏ chặn", "Bỏ chặn %s?", "Tình bạn và lời mời cũ sẽ không tự khôi phục.",
                Relationship.NONE, "Đã bỏ chặn", false);

        private final String label;
        private final String question;
        private final String detail;
        private final Relationship next;
        private final String status;
        private final boolean destructive;

        ContactAction(String label, String question, String detail, Relationship next, String status,
                boolean destructive) {
            this.label = label;
            this.question = question;
            this.detail = detail;
            this.next = next;
            this.status = status;
            this.destructive = destructive;
        }
    }

    private enum ActionTone {
        PRIMARY("contacts-btn-primary"),
        SECONDARY("contacts-btn-secondary"),
        QUIET("contacts-btn-quiet"),
        DANGER_QUIET("contacts-btn-danger-quiet");

        private final String styleClass;

        ActionTone(String styleClass) {
            this.styleClass = styleClass;
        }
    }

    private static final String CHAT_TOOLTIP = "Nhắn tin trực tiếp";
    private static final String GROUP_TOOLTIP = "Tạo nhóm trò chuyện mới";

    @FXML private BorderPane contactsRoot;
    @FXML private ToggleGroup contactsTabs;
    @FXML private ToggleButton contactsTabAll;
    @FXML private ToggleButton contactsTabOnline;
    @FXML private ToggleButton contactsTabRequests;
    @FXML private ToggleButton contactsTabSearch;
    @FXML private ToggleButton contactsTabBlocked;
    @FXML private TextField contactsFilter;
    @FXML private StackPane contactsSearchRow;
    @FXML private ScrollPane contactsScroll;
    @FXML private Label contactsTitle;
    @FXML private Label contactsCount;
    @FXML private Label contactsStatus;
    @FXML private VBox contactsList;

    private List<ContactItem> users = MockData.create().users().stream()
            .filter(user -> !user.id().equals(MockData.PREVIEW_USER_ID))
            .filter(user -> user.status() == com.chatsystem.desktop.mock.model.MockUser.Status.ACTIVE)
            .map(user -> new ContactItem(user.id(), user.username(), user.fullName(),
                    PresenceStatus.valueOf(user.presence().name()),
                    Relationship.valueOf(MockContacts.initialRelationships().getOrDefault(user.id(), MockContacts.Relationship.NONE).name()), null))
            .toList();
    private final Map<String, Relationship> relationships = new HashMap<>();
    private UserRelationshipService service;
    private AsyncViewLoader<String, List<ContactItem>> loader;
    private AutoCloseable subscription;
    private Timeline refreshTimer;
    private final PauseTransition searchDelay = new PauseTransition(Duration.millis(250));
    private boolean busy;
    private boolean loadFailed;
    private final Map<String, UUID> sendAttempts = new java.util.concurrent.ConcurrentHashMap<>();
    private long activation;

    private final Map<Tab, Label> tabCountLabels = new EnumMap<>(Tab.class);
    private final Map<Tab, ToggleButton> tabButtons = new EnumMap<>(Tab.class);
    private ViewNavigator navigator;
    private Dialog<ButtonType> confirmation;
    private Tab tab;

    @FXML
    private void initialize() {
        setupNavTab(contactsTabAll, Tab.ALL, true);
        setupNavTab(contactsTabOnline, Tab.ONLINE, true);
        setupNavTab(contactsTabRequests, Tab.REQUESTS, true);
        setupNavTab(contactsTabSearch, Tab.SEARCH, false);
        setupNavTab(contactsTabBlocked, Tab.BLOCKED, true);

        contactsSearchRow.managedProperty().bind(contactsSearchRow.visibleProperty());
        contactsStatus.managedProperty().bind(contactsStatus.visibleProperty());
        contactsTabs.selectedToggleProperty().addListener((observable, previous, selected) -> {
            if (selected == null) {
                contactsTabs.selectToggle(previous);
            } else if (selected.getUserData() != tab) {
                selectTab((Tab) selected.getUserData());
            }
        });
        contactsFilter.textProperty().addListener((observable, previous, current) -> {
            contactsStatus.setVisible(false);
            if (service == null) render();
            else {
                loader.cancelCurrent();
                searchDelay.playFromStart();
            }
            contactsScroll.setVvalue(0);
        });
        users.forEach(user -> relationships.put(user.id(), user.relationship()));
        searchDelay.setOnFinished(event -> reload());
        contactsTabs.selectToggle(contactsTabAll);
    }

    private void setupNavTab(ToggleButton toggle, Tab item, boolean showCount) {
        toggle.setUserData(item);
        tabButtons.put(item, toggle);

        Node icon = toggle.getGraphic();
        if (icon != null) {
            icon.setMouseTransparent(true);
        }
        StackPane iconBox = icon != null ? new StackPane(icon) : new StackPane();
        iconBox.getStyleClass().add("contacts-nav-icon-box");

        Label label = new Label(toggle.getText());
        label.getStyleClass().add("contacts-nav-label");
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(label, Priority.ALWAYS);

        HBox content = new HBox(10, iconBox, label);
        content.setAlignment(Pos.CENTER_LEFT);
        if (showCount) {
            Label count = new Label("0");
            count.getStyleClass().add("contacts-nav-count");
            count.setMinWidth(Region.USE_PREF_SIZE);
            content.getChildren().add(count);
            tabCountLabels.put(item, count);
        }

        content.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(0, toggle.getWidth() - 26), toggle.widthProperty()));

        toggle.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        toggle.setGraphic(content);
        toggle.setAccessibleText(item.title);
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        this.navigator = navigator;
        activation++;
        if (UserApplication.getAuthService(navigator).isPresent()) {
            service = UserRelationshipService.forWindow(navigator);
            users = List.of();
            relationships.clear();
            loader = new AsyncViewLoader<>(service::sessionMarker, List::isEmpty, this::loaded);
            subscription = service.subscribe(() -> Platform.runLater(() -> { if (this.navigator != null && !busy) reload(); }));
            refreshTimer = new Timeline(new KeyFrame(Duration.seconds(5), event -> { if (!busy) reload(); }));
            refreshTimer.setCycleCount(Timeline.INDEFINITE);
            refreshTimer.play();
            reload();
        } else { render(); }
    }

    @Override
    public void onLeave() {
        navigator = null;
        activation++;
        searchDelay.stop();
        if (refreshTimer != null) refreshTimer.stop();
        if (loader != null) loader.close();
        if (subscription != null) {
            try { subscription.close(); } catch (Exception ignored) { }
            subscription = null;
        }
        setBusy(false);
        if (confirmation != null) {
            confirmation.close();
        }
    }

    private void selectTab(Tab next) {
        tab = next;
        contactsTitle.setText(tab.title);
        contactsSearchRow.setVisible(tab != Tab.BLOCKED);
        contactsFilter.setPromptText(tab.prompt);
        contactsFilter.setAccessibleText(tab.prompt);
        contactsStatus.setVisible(false);
        if (contactsFilter.getText().isEmpty()) {
            if (service == null) render(); else reload();
        } else {
            contactsFilter.clear();
        }
        contactsScroll.setVvalue(0);
    }

    private void reload() {
        if (service == null || loader == null || navigator == null || busy) return;
        loader.load(tab.name() + ":" + contactsFilter.getText(),
                () -> service.load(tab.name(), contactsFilter.getText().strip()));
    }

    private void loaded(ViewLoadState<List<ContactItem>> state) {
        if (navigator == null || state.refreshing()) return;
        if (state.status() == ViewLoadStatus.LOADING) {
            contactsCount.setText("Đang tải…");
            contactsList.getChildren().setAll(new ContactListSkeleton());
            return;
        }
        if (state.data() != null || state.status() == ViewLoadStatus.EMPTY || state.failure() != null) {
            users = state.data() == null ? List.of() : state.data();
            relationships.clear();
            users.forEach(user -> relationships.put(user.id(), user.relationship()));
        }
        if (state.failure() != null && requiresSignIn(state.failure())) {
            UserApplication.getAuthService(navigator).ifPresent(auth -> auth.sessionStore().clear());
            navigator.reset(UserViews.SIGN_IN);
            return;
        }
        if (state.failure() != null) {
            loadFailed = true;
            if (state.failure().httpStatus() == 0 || state.failure().httpStatus() >= 500) service.markPresenceUnknown();
        } else if (loadFailed) {
            contactsStatus.setVisible(false);
            loadFailed = false;
        }
        if (state.failure() != null && state.data() == null) {
            contactsCount.setText("Chưa tải được dữ liệu");
            tabCountLabels.values().forEach(label -> label.setText("—"));
            Label title = new Label("Không tải được danh sách");
            title.getStyleClass().add("contacts-empty-title");
            contactsList.getChildren().setAll(title);
        } else {
            render();
        }
        if (state.failure() != null) {
            contactsStatus.setText(state.failure().message());
            contactsStatus.setVisible(true);
            Button retry = new Button("Thử lại");
            retry.getStyleClass().addAll("contacts-btn", "contacts-btn-secondary");
            retry.setOnAction(event -> reload());
            contactsList.getChildren().add(retry);
        }
    }

    private void render() {
        updateTabCounts();

        String query = contactsFilter.getText().strip().toLowerCase(Locale.ROOT);
        List<ContactItem> visible = users.stream()
                .filter(user -> matchesTab(user, query))
                .filter(user -> matchesQuery(user, query))
                .toList();
        contactsCount.setText(service != null && tab == Tab.ONLINE && !service.presenceKnown()
                ? "Đang đồng bộ…" : visible.size() + " " + tab.countUnit);
        if (visible.isEmpty()) {
            renderEmptyState(query);
            if (service != null && tab == Tab.ONLINE && !service.presenceKnown()) {
                ((Label) contactsList.lookup("#contactsEmpty")).setText("Đang đồng bộ trạng thái online…");
            }
        } else {
            VBox group = new VBox();
            group.getStyleClass().add("contacts-group");
            group.setMinWidth(0);
            List<HBox> rows = visible.stream().map(this::row).toList();
            rows.getFirst().getStyleClass().add("is-first");
            rows.getLast().getStyleClass().add("is-last");
            group.getChildren().setAll(rows);
            contactsList.getChildren().setAll(group);
        }
    }

    private void renderEmptyState(String query) {
        FontIcon icon = new FontIcon(tab.emptyIcon);
        icon.setIconSize(18);
        icon.setMouseTransparent(true);
        StackPane iconWrap = new StackPane(icon);
        iconWrap.getStyleClass().add("contacts-empty-icon");

        Label empty = new Label(query.isEmpty() ? tab.emptyText : "Không có kết quả phù hợp");
        empty.setId("contactsEmpty");
        empty.setWrapText(true);
        empty.getStyleClass().add("contacts-empty-title");

        Label hint = new Label(query.isEmpty() ? tab.emptyHint : "Thử nhập họ tên hoặc @username khác");
        hint.setWrapText(true);
        hint.getStyleClass().add("contacts-empty-hint");

        VBox panel = new VBox(12, iconWrap, new VBox(4, empty, hint));
        panel.setAlignment(Pos.CENTER);
        ((VBox) panel.getChildren().get(1)).setAlignment(Pos.CENTER);
        panel.getStyleClass().add("contacts-empty");
        contactsList.getChildren().setAll(panel);
    }

    private void updateTabCounts() {
        int allCount = 0;
        int onlineCount = 0;
        int requestsCount = 0;
        int blockedCount = 0;
        for (ContactItem user : users) {
            Relationship rel = relationship(user);
            if (rel == Relationship.FRIEND) {
                allCount++;
                if (isOnline(user)) {
                    onlineCount++;
                }
            } else if (rel == Relationship.INCOMING) {
                requestsCount++;
            } else if (rel == Relationship.BLOCKED) {
                blockedCount++;
            }
        }
        setTabCount(Tab.ALL, allCount, false);
        setTabCount(Tab.ONLINE, onlineCount, false);
        if (service != null && !service.presenceKnown()) tabCountLabels.get(Tab.ONLINE).setText("—");
        setTabCount(Tab.REQUESTS, requestsCount, requestsCount > 0);
        setTabCount(Tab.BLOCKED, blockedCount, false);
    }

    private void setTabCount(Tab target, int count, boolean pending) {
        Label countLabel = tabCountLabels.get(target);
        if (countLabel != null) {
            countLabel.setText(String.valueOf(count));
            if (pending && !countLabel.getStyleClass().contains("is-pending")) {
                countLabel.getStyleClass().add("is-pending");
            } else if (!pending) {
                countLabel.getStyleClass().remove("is-pending");
            }
        }
        ToggleButton toggle = tabButtons.get(target);
        if (toggle != null) {
            toggle.setAccessibleText(target.title + ", " + count);
        }
    }

    private boolean matchesTab(ContactItem user, String query) {
        Relationship relationship = relationship(user);
        return switch (tab) {
            case ALL -> relationship == Relationship.FRIEND;
            case ONLINE -> relationship == Relationship.FRIEND && isOnline(user);
            case REQUESTS -> relationship == Relationship.INCOMING;
            case SEARCH -> !query.isEmpty()
                    && relationship != Relationship.BLOCKED && relationship != Relationship.BLOCKED_ME;
            case BLOCKED -> relationship == Relationship.BLOCKED;
        };
    }

    private boolean matchesQuery(ContactItem user, String query) {
        return tab == Tab.BLOCKED || user.matches(query, tab == Tab.SEARCH);
    }

    private boolean isOnline(ContactItem user) {
        return user.presence() == PresenceStatus.ONLINE && (service == null || service.presenceKnown());
    }

    private HBox row(ContactItem user) {
        Label avatar = new Label(ConversationAvatar.initials(user.fullName()));
        avatar.getStyleClass().add("contacts-avatar");

        StackPane avatarWrap = new StackPane(avatar);
        avatarWrap.getStyleClass().add("contacts-avatar-wrap");
        if ((tab == Tab.ALL || tab == Tab.ONLINE) && isOnline(user)) {
            Region presenceDot = new Region();
            presenceDot.getStyleClass().add("contacts-presence-badge");
            StackPane.setAlignment(presenceDot, Pos.BOTTOM_RIGHT);
            avatarWrap.getChildren().add(presenceDot);
        }

        Label name = new Label(user.fullName());
        name.getStyleClass().add("contacts-name");

        Label username = new Label("@" + user.username());
        username.getStyleClass().add("contacts-handle");

        Label separator = new Label("·");
        separator.getStyleClass().add("contacts-meta-sep");

        HBox metadata = new HBox(6, username, separator, relationshipStatus(user));
        metadata.setAlignment(Pos.CENTER_LEFT);

        VBox identity = new VBox(2, name, metadata);
        identity.setMinWidth(0);
        HBox.setHgrow(identity, Priority.ALWAYS);

        HBox row = new HBox(12, avatarWrap, identity, actions(user));
        row.setId("contact-" + user.id());
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("contacts-row");
        return row;
    }

    private Label relationshipStatus(ContactItem user) {
        Label status = new Label(switch (tab) {
            case ALL, ONLINE -> (user.presence() == null || (service != null && !service.presenceKnown())) ? "Chưa rõ trạng thái" : isOnline(user) ? "Đang hoạt động" : "Ngoại tuyến";
            case REQUESTS -> "Chờ phản hồi";
            case BLOCKED -> "Bạn đã chặn";
            case SEARCH -> switch (relationship(user)) {
                case FRIEND -> "Bạn bè";
                case INCOMING -> "Đã nhận lời mời";
                case OUTGOING -> "Đã gửi lời mời";
                default -> "Chưa kết bạn";
            };
        });
        if ((tab == Tab.ALL || tab == Tab.ONLINE) && isOnline(user)) {
            status.getStyleClass().add("contacts-online");
        } else {
            status.getStyleClass().add("contacts-meta");
        }
        return status;
    }

    private HBox actions(ContactItem user) {
        HBox actions = new HBox(8);
        actions.setMinWidth(Region.USE_PREF_SIZE);
        actions.setAlignment(Pos.CENTER_RIGHT);
        List<? extends Node> buttons = switch (tab) {
            case ALL -> List.of(
                    chat(user),
                    confirmationAction(user, "unfriend", ContactAction.UNFRIEND, ActionTone.QUIET),
                    confirmationAction(user, "block", ContactAction.BLOCK, ActionTone.DANGER_QUIET));
            case ONLINE -> List.of(
                    chat(user),
                    group(user));
            case REQUESTS -> List.of(
                    button(user, "accept", "Đồng ý", ActionTone.PRIMARY,
                            () -> resolveRequest(user, true)),
                    button(user, "decline", "Từ chối", ActionTone.QUIET,
                            () -> resolveRequest(user, false)));
            case SEARCH -> switch (relationship(user)) {
                case FRIEND -> List.of(chat(user), group(user));
                case INCOMING -> List.of(
                        chat(user),
                        button(user, "view-request", "Xem lời mời", ActionTone.SECONDARY, () -> {
                            contactsTabs.selectToggle(contactsTabRequests);
                            contactsFilter.setText(user.fullName());
                            contactsFilter.requestFocus();
                        }));
                case OUTGOING -> List.of(chat(user),
                        button(user, "withdraw", "Thu hồi lời mời", ActionTone.QUIET, () -> cancelRequest(user)));
                default -> List.of(
                        chat(user),
                        button(user, "invite", "Kết bạn", ActionTone.PRIMARY,
                                () -> sendRequest(user)));
            };
            case BLOCKED -> List.of(confirmationAction(user, "unblock", ContactAction.UNBLOCK, ActionTone.SECONDARY));
        };
        actions.getChildren().setAll(buttons);
        return actions;
    }

    private Button chat(ContactItem user) {
        Button button = button(user, "chat", "Nhắn tin", ActionTone.SECONDARY,
                () -> navigator.navigate(UserViews.CONVERSATIONS, new UserViewInputs.DirectChat(user.id())));
        button.setTooltip(new Tooltip(CHAT_TOOLTIP));
        button.setAccessibleHelp(CHAT_TOOLTIP);
        return button;
    }

    private Button group(ContactItem user) {
        Button button = button(user, "group", "Tạo nhóm", ActionTone.QUIET,
                () -> navigator.showModal(UserViews.CREATE_GROUP, new UserViewInputs.CreateGroup(List.of(user.id()))));
        button.setTooltip(new Tooltip(GROUP_TOOLTIP));
        button.setAccessibleHelp(GROUP_TOOLTIP);
        return button;
    }

    private static Button button(ContactItem user, String action, String label, ActionTone tone, Runnable handler) {
        Button button = new Button(label);
        button.setId("contact-" + action + "-" + user.id());
        button.setAccessibleText(label + " · " + user.fullName());
        button.getStyleClass().addAll("contacts-btn", tone.styleClass);
        button.setOnAction(event -> handler.run());
        return button;
    }

    private Relationship relationship(ContactItem user) {
        return relationships.getOrDefault(user.id(), Relationship.NONE);
    }

    private static boolean requiresSignIn(LoadFailure error) {
        return error.isSessionExpired() || error.errorCode() == com.chatsystem.common.api.ErrorCode.ACCOUNT_LOCKED
                || error.errorCode() == com.chatsystem.common.api.ErrorCode.ACCOUNT_DELETED
                || error.errorCode() == com.chatsystem.common.api.ErrorCode.EMAIL_NOT_VERIFIED
                || error.errorCode() == com.chatsystem.common.api.ErrorCode.SESSION_SCOPE_MISMATCH;
    }

    private void setBusy(boolean value) {
        busy = value;
        contactsList.setDisable(value);
        contactsFilter.setDisable(value);
        contactsTabs.getToggles().forEach(toggle -> ((ToggleButton) toggle).setDisable(value));
    }

    private void perform(Supplier<CompletableFuture<String>> operation) {
        if (busy || navigator == null) return;
        long entered = activation;
        Object session = service.sessionMarker();
        loader.cancelCurrent();
        setBusy(true);
        loadFailed = false;
        contactsStatus.setText("Đang xử lý…");
        contactsStatus.setVisible(true);
        CompletableFuture<String> future;
        try { future = operation.get(); }
        catch (RuntimeException failure) { future = CompletableFuture.failedFuture(failure); }
        future.whenComplete((message, failure) -> Platform.runLater(() -> {
            if (navigator == null || activation != entered || !java.util.Objects.equals(session, service.sessionMarker())) return;
            setBusy(false);
            if (failure == null) contactsStatus.setText(message);
            else {
                var error = LoadFailure.fromThrowable(failure);
                if (requiresSignIn(error)) {
                    UserApplication.getAuthService(navigator).ifPresent(auth -> auth.sessionStore().clear());
                    navigator.reset(UserViews.SIGN_IN);
                    return;
                }
                contactsStatus.setText(error.message() + " Danh sách sẽ được đối chiếu lại; không tự gửi lặp thao tác.");
            }
            contactsStatus.setVisible(true);
            // A write may revoke visibility, even if its response was lost. Do not retain the old snapshot.
            loader.reset();
            reload();
        }));
    }

    private void sendRequest(ContactItem user) {
        if (service == null) { change(user, Relationship.OUTGOING, "Đã gửi lời mời tới"); return; }
        UUID requestId = sendAttempts.computeIfAbsent(user.id(), ignored -> UUID.randomUUID());
        perform(() -> service.send(UUID.fromString(user.id()), requestId).thenApply(result -> {
            sendAttempts.remove(user.id());
            return result.status() == FriendRequestStatus.PENDING ? "Đã gửi lời mời tới " + user.fullName()
                    : "Lời mời hiện có trạng thái " + result.status() + ". Đang cập nhật quan hệ.";
        }));
    }

    private void cancelRequest(ContactItem user) {
        if (service == null) { change(user, Relationship.NONE, "Đã thu hồi lời mời tới"); return; }
        if (!user.canWithdraw()) { reload(); return; }
        perform(() -> service.cancel(user.requestId()).thenApply(result -> {
            sendAttempts.remove(user.id()); // A later send is a new intent and must use a new UUID.
            return result.status() == FriendRequestStatus.CANCELLED
                    && result.cancelReason() == FriendRequestCancelReason.SENDER_WITHDREW
                    ? "Đã thu hồi lời mời tới " + user.fullName()
                    : "Lời mời đã được xử lý: " + result.status() + ". Đang cập nhật quan hệ.";
        }));
    }

    private void resolveRequest(ContactItem user, boolean accept) {
        if (service == null) {
            change(user, accept ? Relationship.FRIEND : Relationship.NONE, accept ? "Đã chấp nhận lời mời từ" : "Đã từ chối lời mời từ");
            return;
        }
        if (user.requestId() == null) { reload(); return; }
        perform(() -> service.resolve(user.requestId(), accept).thenApply(result -> {
            var expected = accept ? FriendRequestStatus.ACCEPTED : FriendRequestStatus.REJECTED;
            return result.status() == expected ? (accept ? "Đã chấp nhận lời mời từ " : "Đã từ chối lời mời từ ") + user.fullName()
                    : "Lời mời đã được xử lý: " + result.status() + ". Đang cập nhật quan hệ.";
        }));
    }

    private void change(ContactItem user, Relationship next, String message) {
        if (next == Relationship.NONE) {
            relationships.remove(user.id());
        } else {
            relationships.put(user.id(), next);
        }
        render();
        contactsStatus.setText(message + " " + user.fullName());
        contactsStatus.setVisible(true);
        if (tab == Tab.BLOCKED) {
            contactsTabBlocked.requestFocus();
        } else {
            contactsFilter.requestFocus();
        }
    }

    private Button confirmationAction(ContactItem user, String id, ContactAction action, ActionTone tone) {
        return button(user, id, action.label, tone, () -> confirm(user, action));
    }

    private void confirm(ContactItem user, ContactAction action) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(contactsRoot.getScene().getWindow());
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.initStyle(StageStyle.UNDECORATED);
        String question = action.question.formatted(user.fullName());
        dialog.setTitle(question);
        var pane = dialog.getDialogPane();
        pane.setId("contactsConfirmation");
        pane.getStyleClass().add("contacts-confirmation");
        pane.setPrefWidth(400);

        Label title = new Label(question);
        title.setId("contactsConfirmationTitle");
        title.getStyleClass().add("contacts-confirmation-title");
        title.setWrapText(true);
        Label description = new Label(action.detail);
        description.getStyleClass().add("contacts-confirmation-detail");
        description.setWrapText(true);
        pane.setContent(new VBox(8, title, description));

        ButtonType confirm = new ButtonType(action.label, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Quay lại", ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().setAll(cancel, confirm);
        Button confirmButton = (Button) pane.lookupButton(confirm);
        Button cancelButton = (Button) pane.lookupButton(cancel);
        ButtonBar.setButtonUniformSize(confirmButton, false);
        ButtonBar.setButtonUniformSize(cancelButton, false);
        confirmButton.setId("confirm-contact-action");
        confirmButton.setDefaultButton(false);
        if (action.destructive) {
            confirmButton.getStyleClass().add("contacts-confirm-danger");
        }
        cancelButton.setId("cancel-contact-action");
        cancelButton.setDefaultButton(true);
        navigator.themes().apply(pane);
        pane.getStylesheets().addAll(contactsRoot.getStylesheets());
        dialog.setOnHidden(event -> {
            confirmation = null;
            if (dialog.getResult() == confirm && navigator != null) {
                if (service != null) {
                    perform(() -> switch (action) {
                        case UNFRIEND -> service.unfriend(UUID.fromString(user.id())).thenApply(ignored -> "Đã hủy kết bạn với " + user.fullName());
                        case BLOCK -> service.block(UUID.fromString(user.id())).thenApply(ignored -> "Đã chặn " + user.fullName());
                        case UNBLOCK -> service.unblock(UUID.fromString(user.id())).thenApply(ignored -> "Đã bỏ chặn " + user.fullName());
                    });
                } else {
                    change(user, action.next, action.status);
                }
            }
        });
        confirmation = dialog;
        dialog.show();
        cancelButton.requestFocus();
    }
}
