package com.chatsystem.user.controller.messaging;

import com.chatsystem.desktop.mock.model.MockConversation;
import com.chatsystem.desktop.mock.model.MockGroup;
import com.chatsystem.desktop.mock.model.MockMessage;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.user.service.UserRelationshipService;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.dto.messaging.MessageSearchHitDto;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.UiTaskScope;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.skeleton.SearchResultsSkeleton;
import com.chatsystem.user.service.UserMessageSearch;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.util.Duration;
import tools.jackson.databind.JsonNode;
import com.chatsystem.user.control.ConversationAvatar;
import com.chatsystem.user.control.SearchResultCard;
import com.chatsystem.user.controller.group.GroupFormController;
import com.chatsystem.user.messaging.ConversationCatalog;
import com.chatsystem.user.navigation.UserViewInputs;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.Modality;
import javafx.stage.Popup;
import javafx.stage.PopupWindow.AnchorLocation;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

public final class ConversationInfoController implements ViewController {
    private static final PseudoClass MENU_OPEN = PseudoClass.getPseudoClass("menu-open");
    private static final String TOKENS_CSS = Objects.requireNonNull(
            UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css")).toExternalForm();
    private static final String CHAT_CSS = Objects.requireNonNull(
            UserApplication.class.getResource("/com/chatsystem/user/css/chat.css")).toExternalForm();

    @FXML private BorderPane drawerLayout;
    @FXML private Button back;
    @FXML private Label heading;
    @FXML private ScrollPane infoPane;
    @FXML private VBox infoContent;
    @FXML private VBox searchPane;
    @FXML private TextField conversationSearchField;
    @FXML private Label resultCount;
    @FXML private Button previousResult;
    @FXML private Button nextResult;
    @FXML private VBox localResults;

    private final ConversationCatalog catalog = UserViews.CONVERSATIONS_DATA;
    private final Runnable catalogListener = this::onCatalogChanged;
    private final List<SearchResultCard> cards = new ArrayList<>();
    private ViewNavigator navigator;
    private UserViewInputs.MessageSearch search;
    private MockConversation currentChat;
    private List<MockMessage> matches = List.of();
    private int currentIndex = -1;
    private Popup memberActionPopup;
    private HBox activeMenuRow;
    private Dialog<ButtonType> activeDialog;
    private UserChatService liveService;
    private ConversationSummaryDto liveConversation;
    private UUID liveGroupId;
    private Runnable liveFindMessages;
    private Consumer<UUID> liveRevealMessage;
    private Runnable clearLiveHistory;
    private Runnable reportLiveSpam;
    private AsyncViewLoader<UUID, GroupDetailDto> liveLoader;
    private AsyncViewLoader<String, UserMessageSearch.Result> liveSearchLoader;
    private UserMessageSearch liveSearchOperation;
    private final PauseTransition liveSearchDebounce = new PauseTransition(Duration.millis(250));
    private final Map<UUID, String> liveGroupMemberNames = new HashMap<>();
    private final List<MessageSearchHitDto> liveSearchHits = new ArrayList<>();
    private final List<SearchResultCard> liveSearchCards = new ArrayList<>();
    private long liveSearchGeneration;
    private String liveSearchQuery;
    private String liveSearchNextCursor;
    private boolean liveSearchHasMore;
    private int liveCurrentIndex = -1;
    private boolean liveSearchBusy;
    private String liveSearchError;
    private String liveSearchIncomplete = "";
    private UiTaskScope liveTasks;
    private final Label liveFeedback = new Label();
    private boolean preserveLiveFeedback;
    private final Consumer<SocketEvent<JsonNode>> liveListener = event -> Platform.runLater(() -> {
        if (navigator == null) return;
        String eventConversationId = event.payload().path("conversationId").asText("");
        if (liveGroupId != null && event.type().startsWith("group.")
                && eventConversationId.equals(liveGroupId.toString())) {
            loadLiveGroup();
        }
        if (liveConversation != null && liveSearchQuery != null
                && eventConversationId.equals(liveConversation.id().toString())
                && (event.eventType() == SocketEventType.MESSAGE_DELETED_FOR_SELF
                || event.eventType() == SocketEventType.CONVERSATION_CLEARED
                || event.eventType() == SocketEventType.E2EE_KEYS_REQUESTED
                || event.eventType() == SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE)) {
            if (liveSearchLoader != null) liveSearchLoader.reset();
            loadLiveSearch(null);
        }
    });

    @FXML
    private void initialize() {
        back.managedProperty().bind(back.visibleProperty());
        liveFeedback.getStyleClass().setAll("label", "chat-caption");
        liveFeedback.setWrapText(true);
        liveFeedback.managedProperty().bind(liveFeedback.visibleProperty());
        liveFeedback.visibleProperty().bind(liveFeedback.textProperty().isNotEmpty());
        conversationSearchField.textProperty().addListener((observable, old, query) -> {
            if (search != null) {
                renderResults(query);
            } else if (liveConversation != null) {
                scheduleLiveSearch(query);
            }
        });
        conversationSearchField.setOnAction(event -> {
            if (liveConversation != null) {
                liveSearchDebounce.stop();
                startLiveSearch(conversationSearchField.getText());
            }
        });
        conversationSearchField.setOnKeyPressed(event -> {
            if (liveConversation != null && event.getCode() == KeyCode.ESCAPE
                    && !conversationSearchField.getText().isEmpty()) {
                conversationSearchField.clear();
                event.consume();
            }
        });
        liveSearchDebounce.setOnFinished(event -> {
            if (liveConversation != null) {
                startLiveSearch(conversationSearchField.getText());
            }
        });
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        this.navigator = navigator;
        if (UserApplication.isLiveMode() && input instanceof UserViewInputs.Conversation details) {
            liveConversation = null;
            conversationSearchField.clear();
            liveConversation = details.summary();
            liveFindMessages = details.findMessages();
            liveRevealMessage = details.revealMessage();
            clearLiveHistory = details.clearHistory();
            reportLiveSpam = details.reportSpam();
            liveGroupMemberNames.clear();
            resetLiveSearch();
            liveService = UserApplication.getChatService();
            liveService.addListener(liveListener);
            liveSearchLoader = new AsyncViewLoader<>(() -> liveService.session().sessionToken().orElse(null),
                    result -> false, this::onLiveSearchResult);
            if (details.summary().type() == ConversationType.GROUP) enterLive(details.summary().id());
            else {
                liveGroupId = null;
                renderLiveDirect(details);
            }
            return;
        }
        catalog.addChangeListener(catalogListener);
        if (input instanceof UserViewInputs.MessageSearch details) {
            search = details;
            catalog.conversations().stream().filter(chat -> chat.id().equals(details.conversationId()))
                    .findFirst().ifPresent(this::renderInfo);
        }
        showInfo();
    }

    @Override
    public void onLeave() {
        closeMemberMenu();
        closeConfirmDialog();
        liveSearchDebounce.stop();
        catalog.removeChangeListener(catalogListener);
        if (liveService != null) liveService.removeListener(liveListener);
        if (liveLoader != null) liveLoader.close();
        if (liveSearchLoader != null) liveSearchLoader.close();
        if (liveSearchOperation != null) liveSearchOperation.close();
        if (liveTasks != null) liveTasks.close();
        liveConversation = null;
        conversationSearchField.clear();
        resetLiveSearch();
        liveGroupMemberNames.clear();
        liveService = null;
        liveLoader = null;
        liveSearchLoader = null;
        liveSearchOperation = null;
        liveTasks = null;
        liveGroupId = null;
        liveFindMessages = null;
        liveRevealMessage = null;
        clearLiveHistory = null;
        reportLiveSpam = null;
        preserveLiveFeedback = false;
        navigator = null;
    }

    private void enterLive(UUID group) {
        liveGroupId = group;
        liveTasks = new UiTaskScope();
        liveLoader = new AsyncViewLoader<>(() -> liveService.session().sessionToken().orElse(null), data -> false,
                this::onLiveGroup);
        drawerLayout.setCenter(infoPane);
        heading.setText("Thông tin nhóm");
        back.setVisible(false);
        preserveLiveFeedback = false;
        liveFeedback.setId("liveGroupFeedback");
        liveFeedback.setWrapText(true);
        liveFeedback.setText("Đang tải thông tin nhóm...");
        infoContent.getChildren().setAll(liveFeedback);
        loadLiveGroup();
    }

    private void loadLiveGroup() {
        if (navigator != null) liveLoader.load(liveGroupId, () -> liveService.groupDetail(liveGroupId));
    }

    private void onLiveGroup(ViewLoadState<GroupDetailDto> state) {
        if (navigator == null) return;
        if (state.failure() != null) {
            liveFeedback.setText(state.failure().message());
            Button retry = new Button("Thử lại");
            retry.setOnAction(event -> loadLiveGroup());
            infoContent.getChildren().setAll(liveFeedback, retry);
            return;
        }
        if (state.data() != null && !state.refreshing()) renderLiveGroup(state.data());
    }

    private void renderLiveGroup(GroupDetailDto group) {
        closeMemberMenu();
        UUID actor = liveService.session().sessionInfo().orElseThrow().user().id();
        boolean admin = group.members().stream().anyMatch(member -> member.userId().equals(actor)
                && member.role() == GroupMemberRole.ADMIN);
        Label name = new Label(group.name());
        name.setId("liveGroupName");
        name.setWrapText(true);
        name.getStyleClass().add("chat-info-title");
        name.setTextAlignment(TextAlignment.CENTER);
        var avatar = new ConversationAvatar(); avatar.getStyleClass().add("chat-info-avatar");
        avatar.show(group.name(), true, false);
        var status = new Label(group.members().size() + " thành viên · Mã hóa đầu cuối",
                ConversationAvatar.statusGraphic(true, false));
        status.getStyleClass().add("chat-header-status");
        status.setGraphicTextGap(6);
        Label notice = new Label("Thành viên bị xóa sẽ không nhận tin nhắn mới");
        notice.setWrapText(true);
        notice.getStyleClass().add("chat-caption");
        notice.setTextAlignment(TextAlignment.CENTER);
        liveGroupMemberNames.clear();
        group.members().forEach(member -> liveGroupMemberNames.put(member.userId(), member.fullName()));
        var profileInner = new VBox(8, avatar, name, status, notice);
        profileInner.setAlignment(Pos.CENTER);
        var profile = new VBox(12, profileInner,
                action("searchInConversation", "fth-search", "Tìm kiếm trong hội thoại", false, this::showLiveSearch));
        profile.getStyleClass().addAll("chat-drawer-section", "chat-drawer-identity");
        Label count = sectionLabel("Thành viên (" + group.members().size() + ")");
        count.setId("groupMembersHeading");
        if (!preserveLiveFeedback) {
            liveFeedback.setText("");
        }
        preserveLiveFeedback = false;
        Button rename = action("renameConversationGroup", "fth-edit-2", "Đổi tên nhóm", false,
                admin ? () -> openLiveForm(GroupFormController.Mode.RENAME) : null);
        Button add = action("addConversationMember", "fth-user-plus", "Thêm thành viên", false,
                admin ? () -> openLiveForm(GroupFormController.Mode.ADD) : null);
        var memberRows = new VBox(4);
        for (var member : group.members()) {
            Label badge = new Label(ConversationAvatar.initials(member.fullName()));
            badge.getStyleClass().add("chat-info-member-avatar");
            Label identity = new Label(member.fullName() + (actor.equals(member.userId()) ? " (Bạn)" : ""));
            identity.getStyleClass().add("chat-info-member-name"); identity.setTextOverrun(OverrunStyle.ELLIPSIS); identity.setMinWidth(0);
            var nameRow = new HBox(6, identity); nameRow.setAlignment(Pos.CENTER_LEFT);
            if (member.role() == GroupMemberRole.ADMIN) {
                var role = new Label("Admin"); role.setId("member-role-" + member.userId()); role.getStyleClass().add("chat-info-role-badge"); nameRow.getChildren().add(role);
            }
            var handle = new Label("@" + member.username()); handle.getStyleClass().add("chat-info-member-handle");
            var text = new VBox(2, nameRow, handle); text.setMinWidth(0); HBox.setHgrow(text, Priority.ALWAYS);
            HBox row = new HBox(8, badge, text); row.getStyleClass().add("chat-info-member");
            row.setId("group-member-" + member.userId()); row.setAlignment(Pos.CENTER_LEFT);
            if (admin && !actor.equals(member.userId())) {
                Button more = new Button();
                more.setId("groupMemberActions-" + member.userId());
                more.getStyleClass().add("chat-info-member-more");
                more.setGraphic(FontIcon.of(Feather.MORE_HORIZONTAL, 16));
                more.setAccessibleText("Quản lý " + member.fullName());
                more.setTooltip(new Tooltip("Tùy chọn thành viên"));
                more.setOnAction(event -> openLiveMemberMenu(row, group, member, more));
                row.getChildren().add(more);
            }
            memberRows.getChildren().add(row);
        }
        var members = new VBox(8, count, add, memberRows); members.getStyleClass().add("chat-drawer-section");
        var clear = action("clearConversationHistory", "fth-trash-2", "Xóa lịch sử phía mình", false, clearLiveHistory);
        var report = action("reportConversation", "fth-flag", "Báo cáo spam", true, reportLiveSpam);
        var management = new VBox(8, sectionLabel("Quản lý nhóm"), rename, clear, report, liveFeedback);
        management.getStyleClass().add("chat-drawer-section");
        infoContent.getChildren().setAll(profile, members, management);
        infoContent.setDisable(false);
    }

    private void openLiveForm(GroupFormController.Mode mode) {
        navigator.showModal(UserViews.CREATE_GROUP, new GroupFormController.Input(mode, liveGroupId.toString(), group -> {
            if (navigator != null && group.id().equals(liveGroupId)) loadLiveGroup();
        }), true);
    }

    private void mutateLive(CompletableFuture<?> request) {
        infoContent.setDisable(true);
        preserveLiveFeedback = false;
        liveFeedback.setText("");
        UUID group = liveGroupId;
        liveTasks.track(request).whenComplete((value, error) -> Platform.runLater(() -> {
            if (navigator == null || !group.equals(liveGroupId)) return;
            infoContent.setDisable(false);
            if (error != null) {
                var failure = LoadFailure.fromThrowable(error);
                preserveLiveFeedback = true;
                liveFeedback.setText(failure.cause() instanceof IllegalStateException
                        ? Objects.toString(failure.cause().getMessage(), failure.message()) : failure.message());
                return;
            }
            loadLiveGroup();
        }));
    }

    private void onCatalogChanged() {
        if (navigator == null || search == null) {
            return;
        }
        catalog.conversations().stream()
                .filter(chat -> chat.id().equals(search.conversationId()))
                .findFirst()
                .ifPresent(this::renderInfo);
        if (drawerLayout.getCenter() == searchPane) {
            renderResults(conversationSearchField.getText());
        }
    }

    private void renderLiveDirect(UserViewInputs.Conversation details) {
        if (liveTasks != null) liveTasks.close();
        liveTasks = new UiTaskScope();
        liveFeedback.setText("");
        var summary = details.summary();
        boolean online = summary.peerPresence() == PresenceStatus.ONLINE;
        var avatar = new ConversationAvatar();
        avatar.getStyleClass().add("chat-info-avatar");
        avatar.show(summary.title(), false, online);
        var status = new Label(online ? "Đang hoạt động" : "Ngoại tuyến",
                ConversationAvatar.statusGraphic(false, online));
        status.getStyleClass().add("chat-header-status");
        status.setGraphicTextGap(6);
        var identity = conversationIdentity(avatar, summary.title(), status, this::showLiveSearch);
        UUID peerUserId = summary.peerUserId();
        Button blockButton = action("blockConversationPeer", "fth-slash", "Chặn người dùng", true, null);
        if (peerUserId != null) {
            blockButton.setDisable(false);
            blockButton.setOnAction(event -> confirmBlockPeer(peerUserId, summary.title(), blockButton));
        }
        var buttons = new VBox(4,
                blockButton,
                action("clearConversationHistory", "fth-trash-2", "Xóa lịch sử phía mình", false, details.clearHistory()),
                action("selectMessages", "fth-check-square", "Chọn nhiều tin", false, details.selectMessages()),
                action("reportConversation", "fth-flag", "Báo cáo spam", true, details.reportSpam()));
        var options = new VBox(8, sectionLabel("Tùy chọn hội thoại"), buttons, liveFeedback);
        options.getStyleClass().add("chat-drawer-section");
        drawerLayout.setCenter(infoPane);
        heading.setText("Thông tin đoạn chat");
        back.setVisible(false);
        infoContent.getChildren().setAll(identity, options);
        infoContent.setDisable(false);
    }

    private void confirmBlockPeer(UUID peerUserId, String peerTitle, Button blockButton) {
        showConfirmDialog(
                "blockPeerConfirmDialog",
                "Chặn " + peerTitle + "?",
                "blockPeerConfirmTitle",
                "blockPeerConfirmClose",
                "Hủy tình bạn và lời mời. Hai bên không thể nhắn tin riêng hay kết bạn.",
                "blockPeerConfirmCancel",
                "Hủy",
                "blockPeerConfirmSubmit",
                "Chặn",
                "chat-danger-solid",
                () -> blockLivePeer(peerUserId, peerTitle, blockButton));
    }

    private void blockLivePeer(UUID peerUserId, String peerTitle, Button blockButton) {
        if (navigator == null) return;
        var auth = UserApplication.getAuthService(navigator)
                .filter(a -> a.sessionStore().isAuthenticated());
        if (auth.isEmpty()) {
            liveFeedback.setText("Cần đăng nhập lại.");
            return;
        }
        infoContent.setDisable(true);
        liveFeedback.setText("");
        liveTasks.track(UserRelationshipService.forWindow(navigator).block(peerUserId))
                .whenComplete((blocked, error) -> Platform.runLater(() -> {
                    if (navigator == null) return;
                    infoContent.setDisable(false);
                    if (error != null) {
                        var failure = LoadFailure.fromThrowable(error);
                        if (failure.isSessionExpired()) {
                            UserApplication.closeChatSession();
                            navigator.reset(UserViews.SIGN_IN);
                            return;
                        }
                        liveFeedback.setText(failure.message());
                        return;
                    }
                    blockButton.setDisable(true);
                    blockButton.setText("Đã chặn người dùng");
                    liveFeedback.setText("Đã chặn " + peerTitle + ". Bạn có thể bỏ chặn trong Danh bạ.");
                }));
    }

    private VBox conversationIdentity(ConversationAvatar avatar, String name, Label status, Runnable findMessages) {
        var title = new Label(name);
        title.getStyleClass().add("chat-info-title");
        title.setWrapText(true);
        title.setTextAlignment(TextAlignment.CENTER);
        var profile = new VBox(8, avatar, title, status);
        profile.setAlignment(Pos.CENTER);
        var identity = new VBox(12, profile,
                action("searchInConversation", "fth-search", "Tìm kiếm trong hội thoại", false, findMessages));
        identity.getStyleClass().addAll("chat-drawer-section", "chat-drawer-identity");
        return identity;
    }

    private void renderInfo(MockConversation chat) {
        closeMemberMenu();
        currentChat = chat;
        var avatar = new ConversationAvatar();
        avatar.getStyleClass().add("chat-info-avatar");
        avatar.show(chat, catalog);

        var status = new Label(catalog.statusText(chat));
        status.getStyleClass().add("chat-header-status");
        status.setGraphic(ConversationAvatar.statusGraphic(chat, catalog));
        status.setGraphicTextGap(6);
        var identity = conversationIdentity(avatar, chat.title(), status, this::showSearch);
        infoContent.getChildren().setAll(identity);

        if (chat.encrypted()) {
            List<MockGroup.Member> groupMembers = resolveGroupMembers(chat);
            boolean currentUserIsAdmin = catalog.isCurrentUserGroupAdmin(chat.id());
            boolean hasEligibleSuccessor = groupMembers.stream()
                    .map(MockGroup.Member::userId)
                    .filter(id -> !catalog.currentUserId().equals(id))
                    .map(catalog::user)
                    .anyMatch(user -> user.status() == MockUser.Status.ACTIVE);

            var memberRows = new VBox(4);
            for (MockGroup.Member member : groupMembers) {
                MockUser user = catalog.user(member.userId());
                boolean isAdmin = member.role() == MockGroup.Role.ADMIN;
                boolean canManage = catalog.canManageGroupMember(chat.id(), member.userId());
                memberRows.getChildren().add(memberRow(chat, user, isAdmin, canManage));
            }

            Label membersHeading = sectionLabel("Thành viên (" + groupMembers.size() + ")");
            membersHeading.setId("groupMembersHeading");
            var members = new VBox(8, membersHeading,
                    action("addConversationMember", "fth-user-plus", "Thêm thành viên", false,
                            () -> openGroupForm(chat, GroupFormController.Mode.ADD)),
                    memberRows);
            members.getStyleClass().add("chat-drawer-section");
            infoContent.getChildren().add(members);

            var groupButtons = new VBox(4);
            if (currentUserIsAdmin) {
                groupButtons.getChildren().add(action("renameConversationGroup", "fth-edit-2", "Đổi tên nhóm", false,
                        () -> openGroupForm(chat, GroupFormController.Mode.RENAME)));
                groupButtons.getChildren().add(action("resignConversationAdmin", "fth-shield", "Chọn Admin kế nhiệm", false,
                        hasEligibleSuccessor ? () -> openGroupForm(chat, GroupFormController.Mode.SUCCESSOR) : null));
            }
            groupButtons.getChildren().addAll(
                    action("clearConversationHistory", "fth-trash-2", "Xóa lịch sử phía mình", false, null),
                    action("reportConversation", "fth-flag", "Báo cáo spam", true,
                            () -> navigator.showModal(UserViews.REPORT_SPAM,
                                    new UserViewInputs.ReportSpam(chat.id(), List.of()), true)),
                    action("leaveConversationGroup", "fth-log-out", "Rời nhóm", true, null));
            var groupOptions = new VBox(8, sectionLabel("Quản lý nhóm"), groupButtons);
            groupOptions.getStyleClass().add("chat-drawer-section");
            infoContent.getChildren().add(groupOptions);
        } else {
            var optionButtons = new VBox(4,
                    action("blockConversationPeer", "fth-slash", "Chặn người dùng", true, null),
                    action("clearConversationHistory", "fth-trash-2", "Xóa lịch sử phía mình", false, null),
                    action("reportConversation", "fth-flag", "Báo cáo spam", true,
                            () -> navigator.showModal(UserViews.REPORT_SPAM,
                                    new UserViewInputs.ReportSpam(chat.id(), List.of()), true)));
            var options = new VBox(8, sectionLabel("Tùy chọn hội thoại"), optionButtons);
            options.getStyleClass().add("chat-drawer-section");
            infoContent.getChildren().add(options);
        }
    }

    private List<MockGroup.Member> resolveGroupMembers(MockConversation chat) {
        List<MockGroup.Member> raw = catalog.groupMembers(chat.id());
        if (raw.isEmpty()) {
            return chat.participantIds().stream()
                    .map(id -> new MockGroup.Member(id, MockGroup.Role.MEMBER))
                    .toList();
        }
        return raw.stream()
                .sorted(Comparator.comparing(member -> member.role() != MockGroup.Role.ADMIN))
                .toList();
    }

    private void openGroupForm(MockConversation chat, GroupFormController.Mode mode) {
        closeMemberMenu();
        var route = mode == GroupFormController.Mode.SUCCESSOR
                ? UserViews.ASSIGN_SUCCESSOR_ADMIN
                : UserViews.CREATE_GROUP;
        navigator.showModal(route, new GroupFormController.Input(mode, chat.id()), true);
    }

    private static Label sectionLabel(String text) {
        var label = new Label(text);
        label.getStyleClass().add("chat-section-label");
        return label;
    }

    private Button action(String id, String iconLiteral, String text, boolean danger, Runnable handler) {
        var icon = new FontIcon(iconLiteral);
        icon.setIconSize(15);
        var button = new Button(text, icon);
        button.setId(id);
        button.setWrapText(true);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setAlignment(Pos.CENTER_LEFT);
        button.getStyleClass().add("chat-drawer-action");
        if (danger) {
            button.getStyleClass().add("chat-drawer-danger");
        }
        if (handler == null) {
            button.setDisable(true);
        } else {
            button.setOnAction(event -> handler.run());
        }
        return button;
    }

    private HBox memberRow(MockConversation chat, MockUser member, boolean isAdmin, boolean canManage) {
        Label badge = new Label(ConversationAvatar.initials(member.fullName()));
        badge.getStyleClass().add("chat-info-member-avatar");

        StackPane avatarWrap = new StackPane(badge);
        avatarWrap.getStyleClass().add("chat-info-member-avatar-wrap");
        avatarWrap.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        if (member.presence() == MockUser.Presence.ONLINE) {
            Region onlineDot = new Region();
            onlineDot.getStyleClass().add("chat-info-member-online");
            StackPane.setAlignment(onlineDot, Pos.BOTTOM_RIGHT);
            avatarWrap.getChildren().add(onlineDot);
        }

        String displayName = catalog.currentUserId().equals(member.id())
                ? member.fullName() + " (Bạn)"
                : member.fullName();
        Label name = new Label(displayName);
        name.getStyleClass().add("chat-info-member-name");
        name.setTextOverrun(OverrunStyle.ELLIPSIS);
        name.setMinWidth(0);

        HBox nameRow = new HBox(6, name);
        nameRow.setAlignment(Pos.CENTER_LEFT);
        if (isAdmin) {
            Label roleBadge = new Label("Admin");
            roleBadge.setId("member-role-" + member.id());
            roleBadge.getStyleClass().add("chat-info-role-badge");
            roleBadge.setMinWidth(Region.USE_PREF_SIZE);
            nameRow.getChildren().add(roleBadge);
        }

        Label handle = new Label("@" + member.username());
        handle.getStyleClass().add("chat-info-member-handle");
        handle.setTextOverrun(OverrunStyle.ELLIPSIS);

        VBox text = new VBox(2, nameRow, handle);
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);

        HBox row = new HBox(8, avatarWrap, text);
        row.setId("member-row-" + member.id());
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("chat-info-member");

        if (canManage) {
            Button more = new Button();
            more.setId("member-menu-" + member.id());
            more.getStyleClass().add("chat-info-member-more");
            more.setGraphic(FontIcon.of(Feather.MORE_HORIZONTAL, 16));
            more.setAccessibleText("Quản lý thành viên " + member.fullName());
            more.setTooltip(new Tooltip("Tùy chọn thành viên"));
            more.setOnAction(event -> openMemberMenu(row, chat, member, isAdmin, more));
            row.getChildren().add(more);
        }
        return row;
    }

    private void openMemberMenu(HBox row, MockConversation chat, MockUser member, boolean isAdmin, Button anchor) {
        VBox menu = prepareMemberMenu(row);
        if (menu == null) {
            return;
        }
        if (isAdmin) {
            menu.getChildren().add(memberMenuItem("memberActionRevokeAdmin", "Thu hồi quyền Admin",
                    Feather.SHIELD_OFF, false, () -> confirmAdminRoleChange(chat, member, false)));
        } else {
            menu.getChildren().add(memberMenuItem("memberActionGrantAdmin", "Cấp quyền Admin",
                    Feather.SHIELD, false, () -> confirmAdminRoleChange(chat, member, true)));
        }
        menu.getChildren().add(memberMenuItem("memberActionRemove", "Xóa khỏi nhóm",
                Feather.USER_MINUS, true, () -> confirmRemoveMember(chat, member)));
        showMemberMenuPopup(row, menu, anchor);
    }

    private void openLiveMemberMenu(HBox row, GroupDetailDto group, GroupDetailDto.Member member, Button anchor) {
        VBox menu = prepareMemberMenu(row);
        if (menu == null) {
            return;
        }
        if (member.role() == GroupMemberRole.MEMBER) {
            menu.getChildren().add(memberMenuItem("grantGroupAdmin-" + member.userId(), "Cấp quyền Admin",
                    Feather.SHIELD, false, () -> showConfirmDialog("grantGroupAdminDialog", "Cấp quyền Admin",
                            "grantGroupAdminTitle", "grantGroupAdminClose", "Cấp quyền quản lý nhóm cho " + member.fullName() + "?",
                            "grantGroupAdminCancel", "Hủy", "grantGroupAdminSubmit", "Cấp Admin", "chat-primary",
                            () -> mutateLive(liveService.grantGroupAdmin(group.id(), member.userId())))));
        }
        menu.getChildren().add(memberMenuItem("removeGroupMember-" + member.userId(), "Xóa khỏi nhóm",
                Feather.USER_MINUS, true, () -> showConfirmDialog("removeGroupMemberDialog", "Xóa thành viên",
                        "removeGroupMemberTitle", "removeGroupMemberClose", "Xóa " + member.fullName() + " khỏi nhóm?",
                        "removeGroupMemberCancel", "Hủy", "removeGroupMemberSubmit", "Xóa", "chat-danger-solid",
                        () -> mutateLive(liveService.removeGroupMember(group.id(), member.userId())))));
        showMemberMenuPopup(row, menu, anchor);
    }

    private VBox prepareMemberMenu(HBox row) {
        if (memberActionPopup != null && memberActionPopup.isShowing() && activeMenuRow == row) {
            closeMemberMenu();
            return null;
        }
        closeMemberMenu();
        VBox menu = new VBox(2);
        menu.setId("memberActionMenu");
        menu.getStyleClass().add("chat-message-menu");
        menu.setFocusTraversable(true);
        navigator.themes().apply(menu);
        menu.getStylesheets().addAll(TOKENS_CSS, CHAT_CSS);
        return menu;
    }

    private void showMemberMenuPopup(HBox row, VBox menu, Button anchor) {

        Popup popup = new Popup();
        popup.setAutoHide(true);
        popup.setHideOnEscape(true);
        popup.setAnchorLocation(AnchorLocation.WINDOW_TOP_LEFT);
        popup.getContent().add(menu);
        popup.setOnHidden(event -> {
            if (activeMenuRow == row) {
                row.pseudoClassStateChanged(MENU_OPEN, false);
                activeMenuRow = null;
            }
            if (memberActionPopup == popup) {
                memberActionPopup = null;
            }
        });

        menu.applyCss();
        menu.layout();
        var menuBounds = menu.getBoundsInParent();
        double shadowOffsetX = -menuBounds.getMinX();
        double shadowOffsetY = -menuBounds.getMinY();
        double cardWidth = menu.prefWidth(-1);
        double cardHeight = menu.prefHeight(-1);

        var anchorBounds = anchor.localToScreen(anchor.getBoundsInLocal());
        var drawerBounds = infoPane.localToScreen(infoPane.getBoundsInLocal());
        var ownerWindow = anchor.getScene() != null ? anchor.getScene().getWindow() : null;

        double cardX = anchorBounds.getMaxX() - cardWidth;
        if (drawerBounds != null) {
            double minX = drawerBounds.getMinX() + 8;
            double maxX = Math.max(minX, drawerBounds.getMaxX() - cardWidth - 8);
            cardX = Math.clamp(cardX, minX, maxX);
        } else if (ownerWindow != null) {
            double minX = ownerWindow.getX() + 8;
            double maxX = Math.max(minX, ownerWindow.getX() + ownerWindow.getWidth() - cardWidth - 8);
            cardX = Math.clamp(cardX, minX, maxX);
        }

        double cardY = anchorBounds.getMaxY() + 4;
        double areaTop = drawerBounds != null ? drawerBounds.getMinY() + 8
                : (ownerWindow != null ? ownerWindow.getY() + 8 : cardY);
        double areaBottom = drawerBounds != null ? drawerBounds.getMaxY() - 8
                : (ownerWindow != null ? ownerWindow.getY() + ownerWindow.getHeight() - 8 : cardY + cardHeight);
        if (cardY + cardHeight > areaBottom) {
            cardY = anchorBounds.getMinY() - cardHeight - 4;
        }
        cardY = Math.clamp(cardY, areaTop, Math.max(areaTop, areaBottom - cardHeight));

        memberActionPopup = popup;
        activeMenuRow = row;
        row.pseudoClassStateChanged(MENU_OPEN, true);
        popup.show(anchor, cardX - shadowOffsetX, cardY - shadowOffsetY);
        menu.requestFocus();
    }

    private Button memberMenuItem(String id, String text, Feather icon, boolean danger, Runnable handler) {
        Button button = new Button(text, FontIcon.of(icon, 14));
        button.setId(id);
        button.setMaxWidth(Double.MAX_VALUE);
        button.getStyleClass().add("chat-message-menu-item");
        if (danger) {
            button.getStyleClass().add("chat-message-menu-danger");
        }
        button.setOnAction(event -> {
            closeMemberMenu();
            handler.run();
        });
        return button;
    }

    private void closeMemberMenu() {
        if (memberActionPopup != null) {
            Popup closing = memberActionPopup;
            memberActionPopup = null;
            closing.hide();
        }
        if (activeMenuRow != null) {
            activeMenuRow.pseudoClassStateChanged(MENU_OPEN, false);
            activeMenuRow = null;
        }
    }

    private void confirmAdminRoleChange(MockConversation chat, MockUser member, boolean grantAdmin) {
        String title = grantAdmin
                ? "Cấp quyền Admin cho " + member.fullName()
                : "Thu hồi quyền Admin của " + member.fullName();
        String bodyText = grantAdmin
                ? member.fullName() + " sẽ có quyền quản trị nhóm tương đương bạn, bao gồm đổi tên nhóm, thêm hoặc xóa thành viên và quản lý quyền Admin."
                : member.fullName() + " sẽ trở về thành viên thường và không còn quyền quản trị nhóm, nhưng vẫn tiếp tục tham gia hội thoại.";
        String confirmText = grantAdmin ? "Cấp quyền" : "Thu hồi quyền";
        showConfirmDialog(
                "memberRoleConfirmDialog",
                title,
                "memberRoleConfirmTitle",
                "memberRoleConfirmClose",
                bodyText,
                "memberRoleConfirmCancel",
                "Hủy",
                "memberRoleConfirmSubmit",
                confirmText,
                "chat-primary",
                () -> catalog.setGroupAdminRole(chat.id(), member.id(), grantAdmin));
    }

    private void confirmRemoveMember(MockConversation chat, MockUser member) {
        String title = "Xóa " + member.fullName() + " khỏi nhóm";
        String bodyText = member.fullName()
                + " sẽ bị loại khỏi nhóm và không thể gửi hay nhận tin nhắn mới. Họ vẫn có thể xem lịch sử trước đây trên thiết bị của mình.";
        showConfirmDialog(
                "memberRemoveConfirmDialog",
                title,
                "memberRemoveConfirmTitle",
                "memberRemoveConfirmClose",
                bodyText,
                "memberRemoveConfirmCancel",
                "Hủy",
                "memberRemoveConfirmSubmit",
                "Xóa khỏi nhóm",
                "chat-danger-solid",
                () -> catalog.removeGroupMember(chat.id(), member.id()));
    }

    private void showConfirmDialog(String dialogId, String titleText, String titleId, String closeButtonId,
                                   String detailText, String cancelId, String cancelText,
                                   String confirmId, String confirmText, String confirmStyleClass,
                                   Runnable onConfirm) {
        closeConfirmDialog();
        Dialog<ButtonType> dialog = new Dialog<>();
        Window owner = drawerLayout.getScene() != null ? drawerLayout.getScene().getWindow() : null;
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.initStyle(StageStyle.UNDECORATED);
        dialog.setTitle(titleText);

        var pane = dialog.getDialogPane();
        pane.setId(dialogId);
        pane.getStyleClass().add("chat-message-dialog");
        pane.setPrefWidth(420);

        Label title = new Label(titleText);
        title.setId(titleId);
        title.getStyleClass().add("chat-message-dialog-title");
        title.setWrapText(true);
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);

        Button closeButton = new Button();
        closeButton.setId(closeButtonId);
        closeButton.getStyleClass().add("chat-icon-btn");
        closeButton.setGraphic(FontIcon.of(Feather.X, 16));
        closeButton.setAccessibleText("Đóng hộp thoại");
        closeButton.setTooltip(new Tooltip("Đóng (Esc)"));

        HBox header = new HBox(12, title, closeButton);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("chat-message-dialog-header");

        Label detail = new Label(detailText);
        detail.getStyleClass().add("chat-message-dialog-detail");
        detail.setWrapText(true);

        VBox body = new VBox(detail);
        body.getStyleClass().add("chat-message-dialog-body");

        pane.setContent(new VBox(header, body));

        ButtonType cancelType = new ButtonType(cancelText, ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirmType = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(cancelType, confirmType);

        Button cancelButton = (Button) pane.lookupButton(cancelType);
        Button confirmButton = (Button) pane.lookupButton(confirmType);
        ButtonBar.setButtonUniformSize(cancelButton, false);
        ButtonBar.setButtonUniformSize(confirmButton, false);
        cancelButton.setId(cancelId);
        cancelButton.getStyleClass().add("chat-dialog-cancel");
        cancelButton.setDefaultButton(true);
        confirmButton.setId(confirmId);
        confirmButton.getStyleClass().add(confirmStyleClass);
        confirmButton.setDefaultButton(false);
        closeButton.setOnAction(event -> cancelButton.fire());

        if (navigator != null) {
            navigator.themes().apply(pane);
        }
        for (String sheet : List.of(TOKENS_CSS, CHAT_CSS)) {
            if (!pane.getStylesheets().contains(sheet)) {
                pane.getStylesheets().add(sheet);
            }
        }

        dialog.setOnHidden(event -> {
            if (activeDialog == dialog) {
                activeDialog = null;
            }
            if (dialog.getResult() == confirmType) {
                onConfirm.run();
            }
        });
        activeDialog = dialog;
        dialog.show();
        Platform.runLater(cancelButton::requestFocus);
    }

    private void closeConfirmDialog() {
        if (activeDialog != null) {
            Dialog<ButtonType> closing = activeDialog;
            activeDialog = null;
            ButtonType cancel = closing.getDialogPane().getButtonTypes().stream()
                    .filter(type -> type.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE)
                    .findFirst().orElse(null);
            if (cancel != null) {
                closing.setResult(cancel);
            }
            closing.close();
        }
    }

    @FXML
    private void showInfo() {
        closeMemberMenu();
        drawerLayout.setCenter(infoPane);
        boolean isGroup = liveConversation != null
                ? liveConversation.type() == ConversationType.GROUP
                : (currentChat != null && (currentChat.kind() == MockConversation.Kind.GROUP || currentChat.encrypted()));
        heading.setText(isGroup ? "Thông tin nhóm" : "Thông tin đoạn chat");
        back.setVisible(false);
    }

    private void showLiveSearch() {
        closeMemberMenu();
        drawerLayout.setCenter(searchPane);
        heading.setText("Tìm trong đoạn chat");
        back.setVisible(true);
        if (liveFindMessages != null) {
            liveFindMessages.run();
        }
        renderLiveSearchState(null);
        conversationSearchField.requestFocus();
    }

    private void scheduleLiveSearch(String query) {
        liveSearchDebounce.stop();
        String trimmed = query == null ? "" : query.strip();
        if (trimmed.isEmpty()) {
            resetLiveSearch();
            renderLiveSearchState(null);
            return;
        }
        if (trimmed.length() > 200) {
            resetLiveSearch();
            resultCount.setText("Nhập từ khóa từ 1 đến 200 ký tự");
            return;
        }
        liveSearchError = null;
        liveSearchBusy = true;
        resultCount.setText("Đang tìm kiếm");
        previousResult.setDisable(true);
        nextResult.setDisable(true);
        localResults.getChildren().setAll(new SearchResultsSkeleton(2));
        liveSearchDebounce.playFromStart();
    }

    private void startLiveSearch(String query) {
        liveSearchDebounce.stop();
        if (navigator == null || liveConversation == null) {
            return;
        }
        String trimmed = query == null ? "" : query.strip();
        if (trimmed.isEmpty()) {
            resetLiveSearch();
            renderLiveSearchState(null);
            return;
        }
        if (trimmed.length() > 200) {
            resetLiveSearch();
            resultCount.setText("Nhập từ khóa từ 1 đến 200 ký tự");
            return;
        }
        resetLiveSearch();
        liveSearchQuery = trimmed;
        if (liveFindMessages != null) {
            liveFindMessages.run();
        }
        loadLiveSearch(null);
    }

    private void resetLiveSearch() {
        liveSearchGeneration++;
        if (liveSearchOperation != null) {
            liveSearchOperation.close();
            liveSearchOperation = null;
        }
        if (liveSearchLoader != null) {
            liveSearchLoader.reset();
        }
        liveSearchQuery = null;
        liveSearchNextCursor = null;
        liveSearchHasMore = false;
        liveCurrentIndex = -1;
        liveSearchBusy = false;
        liveSearchError = null;
        liveSearchIncomplete = "";
        liveSearchHits.clear();
        liveSearchCards.clear();
    }

    private void loadLiveSearch(String cursor) {
        if (navigator == null || liveConversation == null || liveSearchQuery == null || liveSearchLoader == null) {
            return;
        }
        String query = liveSearchQuery;
        boolean group = liveConversation.type() == ConversationType.GROUP;
        if (cursor == null || liveSearchOperation == null) {
            if (liveSearchOperation != null) {
                liveSearchOperation.close();
            }
            liveSearchHits.clear();
            liveSearchCards.clear();
            liveCurrentIndex = -1;
            liveSearchNextCursor = null;
            liveSearchHasMore = false;
            liveSearchIncomplete = "";
            long generation = ++liveSearchGeneration;
            liveSearchOperation = liveService.searchMessages(liveConversation.id(), group, query,
                    progress -> Platform.runLater(() -> {
                        if (navigator != null && generation == liveSearchGeneration && liveSearchBusy) {
                            resultCount.setText("Đang tìm · Đã kiểm tra " + progress.scannedMessages() + " tin"
                                    + (progress.unavailableGroups() == 0 ? "" : " · Chưa đủ khóa"));
                        }
                    }));
        }
        liveSearchError = null;
        liveSearchBusy = true;
        renderLiveSearchState(null);
        var operation = liveSearchOperation;
        liveSearchLoader.load(liveConversation.id() + ":" + query + ":" + cursor, () -> operation.page(cursor));
    }

    private void onLiveSearchResult(ViewLoadState<UserMessageSearch.Result> state) {
        if (navigator == null || liveConversation == null) {
            return;
        }
        if (state.failure() != null) {
            liveSearchBusy = false;
            liveSearchError = state.failure().message();
            renderLiveSearchState(null);
            return;
        }
        if (state.data() == null || state.refreshing()) {
            return;
        }
        liveSearchBusy = false;
        liveSearchError = null;
        var result = state.data();
        result.page().items().forEach(hit -> {
            if (liveSearchHits.stream().noneMatch(existing -> existing.messageId().equals(hit.messageId()))) {
                liveSearchHits.add(hit);
            }
        });
        liveSearchNextCursor = result.page().nextCursor();
        liveSearchHasMore = result.page().hasMore();
        liveSearchIncomplete = (result.unavailableGroups() == 0 && result.unreadableMessages() == 0)
                ? "" : " · Chưa đủ khóa hoặc chưa giải mã hết";
        renderLiveSearchState(result);
    }

    private void renderLiveSearchState(UserMessageSearch.Result result) {
        localResults.getChildren().clear();
        liveSearchCards.clear();
        if (liveSearchError != null) {
            resultCount.setText("Không thể tìm kiếm");
            previousResult.setDisable(true);
            nextResult.setDisable(true);
            var message = new Label(liveSearchError);
            message.setWrapText(true);
            message.getStyleClass().add("chat-caption");
            var retry = new Button("Thử lại");
            retry.setAccessibleText("Thử tìm kiếm lại");
            retry.getStyleClass().add("chat-outline");
            retry.setOnAction(event -> loadLiveSearch(liveSearchHits.isEmpty() ? null : liveSearchNextCursor));
            var feedback = new VBox(8, message, retry);
            feedback.getStyleClass().add("chat-search-feedback");
            localResults.getChildren().add(feedback);
            return;
        }
        if (liveSearchQuery == null && !liveSearchBusy) {
            resultCount.setText("Nhập từ khóa");
            previousResult.setDisable(true);
            nextResult.setDisable(true);
            return;
        }
        if (liveSearchBusy && liveSearchHits.isEmpty()) {
            resultCount.setText("Đang tìm kiếm");
            previousResult.setDisable(true);
            nextResult.setDisable(true);
            localResults.getChildren().add(new SearchResultsSkeleton(2));
            return;
        }
        UUID actor = liveService.session().sessionInfo().map(info -> info.user().id()).orElse(null);
        for (int i = 0; i < liveSearchHits.size(); i++) {
            int index = i;
            var hit = liveSearchHits.get(i);
            String senderName;
            if (Objects.equals(actor, hit.senderUserId())) {
                senderName = "Bạn";
            } else if (liveConversation.type() == ConversationType.GROUP) {
                senderName = liveGroupMemberNames.getOrDefault(hit.senderUserId(), "Thành viên");
            } else {
                senderName = liveConversation.title();
            }
            var card = new SearchResultCard(senderName, hit.snippet(), hit.createdAt(), null,
                    () -> revealLiveHit(index));
            card.setId("drawer-hit-" + hit.messageId());
            if (i == liveCurrentIndex) {
                card.setCurrent(true);
            }
            liveSearchCards.add(card);
        }
        localResults.getChildren().setAll(liveSearchCards);
        if (liveSearchHasMore) {
            Button more = new Button("Thêm kết quả");
            more.setId("moreLocalSearchResults");
            more.getStyleClass().add("chat-outline");
            more.setMaxWidth(Double.MAX_VALUE);
            more.setDisable(liveSearchBusy);
            more.setOnAction(event -> loadLiveSearch(liveSearchNextCursor));
            localResults.getChildren().add(more);
        }
        if (liveCurrentIndex >= 0 && liveCurrentIndex < liveSearchHits.size()) {
            resultCount.setText("Kết quả " + (liveCurrentIndex + 1) + " / " + liveSearchHits.size() + liveSearchIncomplete);
        } else {
            resultCount.setText(liveSearchHits.size() + " kết quả"
                    + (liveSearchHasMore ? "+" : "") + liveSearchIncomplete);
        }
        previousResult.setDisable(liveCurrentIndex <= 0);
        nextResult.setDisable(liveSearchHits.isEmpty() || liveCurrentIndex >= liveSearchHits.size() - 1);
    }

    private void revealLiveHit(int index) {
        if (index < 0 || index >= liveSearchHits.size()) {
            return;
        }
        liveCurrentIndex = index;
        for (int i = 0; i < liveSearchCards.size(); i++) {
            liveSearchCards.get(i).setCurrent(i == index);
        }
        resultCount.setText("Kết quả " + (index + 1) + " / " + liveSearchHits.size() + liveSearchIncomplete);
        previousResult.setDisable(index == 0);
        nextResult.setDisable(index == liveSearchHits.size() - 1);
        if (liveRevealMessage != null) {
            liveRevealMessage.accept(liveSearchHits.get(index).messageId());
        }
    }

    private void showSearch() {
        closeMemberMenu();
        drawerLayout.setCenter(searchPane);
        heading.setText("Tìm trong đoạn chat");
        back.setVisible(true);
        renderResults(conversationSearchField.getText());
        conversationSearchField.requestFocus();
    }

    private void renderResults(String query) {
        String value = query.strip().toLowerCase(Locale.ROOT);
        matches = value.isEmpty() ? List.of() : catalog.messagesFor(search.conversationId()).stream()
                .filter(message -> message.state() != MockMessage.State.RECALLED)
                .filter(message -> message.text().toLowerCase(Locale.ROOT).contains(value)).toList();
        localResults.getChildren().clear();
        cards.clear();
        for (int i = 0; i < matches.size(); i++) {
            int index = i;
            var message = matches.get(i);
            String senderName = message.senderId().equals(catalog.currentUserId())
                    ? "Bạn"
                    : catalog.user(message.senderId()).fullName();
            var result = new SearchResultCard(senderName, message.text(),
                    message.sentAt(), null, () -> reveal(index));
            cards.add(result);
        }
        localResults.getChildren().setAll(cards);
        currentIndex = -1;
        resultCount.setText(value.isEmpty() ? "Nhập từ khóa" : matches.size() + " kết quả");
        previousResult.setDisable(true);
        nextResult.setDisable(matches.isEmpty());
    }

    private void reveal(int index) {
        if (index < 0 || index >= matches.size()) {
            return;
        }
        currentIndex = index;
        for (int i = 0; i < cards.size(); i++) {
            cards.get(i).setCurrent(i == index);
        }
        resultCount.setText("Kết quả " + (index + 1) + " / " + matches.size());
        previousResult.setDisable(index == 0);
        nextResult.setDisable(index == matches.size() - 1);
        search.revealMessage().accept(matches.get(index).id());
    }

    @FXML
    private void previous() {
        if (liveConversation != null) {
            revealLiveHit(liveCurrentIndex - 1);
            return;
        }
        reveal(currentIndex - 1);
    }

    @FXML
    private void next() {
        if (liveConversation != null) {
            revealLiveHit(liveCurrentIndex + 1);
            return;
        }
        reveal(currentIndex + 1);
    }

    @FXML
    private void close() {
        navigator.closeDrawer();
    }
}
