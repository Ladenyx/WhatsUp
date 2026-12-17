package com.chatsystem.user.controller.chat;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.user.controller.group.GroupFormController;
import com.chatsystem.user.controller.report.SpamReportController;
import com.chatsystem.user.messaging.LiveConversationCatalog;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.dto.ai.*;
import com.chatsystem.common.domain.AiAssistMode;
import javafx.scene.layout.Region;
import javafx.stage.Modality;
import javafx.stage.PopupWindow.AnchorLocation;
import atlantafx.base.controls.Popover;
import com.chatsystem.common.socket.*;
import com.chatsystem.desktop.async.*;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.*;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.control.ConversationAvatar;
import com.chatsystem.user.control.ConversationCell;
import com.chatsystem.user.control.ChatMessageRow;
import com.chatsystem.user.control.TypingIndicatorRow;
import com.chatsystem.user.control.SearchResultCard;
import org.kordamp.ikonli.javafx.FontIcon;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.user.service.UserMessageSearch;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.stage.Popup;
import javafx.util.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Live direct-chat view. Mock controllers are used only by the Version 1 preview. */
public final class DirectChatWorkspace {
    private static final Comparator<MessageDto> MESSAGE_ORDER = Comparator.comparing(MessageDto::createdAt)
            .thenComparing(message -> message.id().toString());
    private static final long TYPING_REFRESH_NANOS = java.time.Duration.ofSeconds(3).toNanos();
    private final BorderPane workspace;
    private final VBox emptyWorkspace;
    private final VBox historyArea;
    private final Label status;
    private final ConversationAvatar avatar;
    private final Button infoButton;
    private final ToggleButton groupFilter;
    private final ToggleButton unreadFilter;
    private UUID lastReadRequest;
    private final List<SocketEvent<JsonNode>> updatesDuringLoad = new ArrayList<>();
    private final HBox filterBar;
    private final ScrollPane globalSearch;
    private final VBox globalResults;
    private HBox footer;
    private ToggleButton allFilter;
    private Dialog<ButtonType> peerDialog;
    private Popup reactionPicker;
    private boolean selectionMode;
    private final HBox normalHeader;
    private final HBox selectionHeader;
    private final HBox composer;
    private final HBox selectionActionBar;
    private final Label selectionCount;
    private final UserChatService service;
    private final ViewNavigator navigator;
    private final LiveConversationCatalog reportCatalog;
    private final VBox sidebar;
    private final BorderPane chat;
    private final ListView<ConversationSummaryDto> conversations;
    private final Map<UUID, ConversationSummaryDto> summaries = new HashMap<>();
    private final Map<UUID, MessageDto> messages = new HashMap<>();
    private final Map<UUID, SendMessageRequest> retryRequests = new HashMap<>();
    private final Set<UUID> selectedMessageIds = new HashSet<>();
    private final VBox rows;
    private final ScrollPane scroll;
    private final TextArea draft;
    private final PauseTransition typingIdle = new PauseTransition(Duration.seconds(3.5));
    private final PauseTransition typingExpiry = new PauseTransition();
    private final TypingTracker typing = new TypingTracker();
    private final TypingIndicatorRow typingRow = new TypingIndicatorRow();
    private Set<UUID> sidebarTyping = Set.of();
    private UUID typingConversation;
    private long lastTypingNanos;
    private boolean historyReady;
    private final TextField conversationFilter;
    private final Label title;
    private final Label feedback = new Label();
    private final Button send;
    private final Button aiButton;
    private final Button older = new Button("Tải tin cũ");
    private final Button newer = new Button("Tải tin mới hơn");
    private final Button latest = new Button();
    private final Label newMessagesAlert = new Label("Tin mới nhất");
    private final Button deleteSelected;
    private final Button groupInfo;
    private final Label groupStatus;
    private final AsyncViewLoader<UUID, GroupDetailDto> groupLoader;
    private boolean selectedGroup;
    private final Map<UUID, String> groupMemberNames = new HashMap<>();
    private final Button moreConversations = new Button("Thêm hội thoại");
    private final OlderMessagesHeader olderStatus = new OlderMessagesHeader();
    private final StateContentPane listPane;
    private final StateContentPane historyPane;
    private final Button moreResults = new Button("Thêm kết quả");
    private final Map<UUID, MessageSearchHitDto> searchHits = new LinkedHashMap<>();
    private final PauseTransition searchDebounce = new PauseTransition(Duration.millis(250));
    private final AsyncViewLoader<String, CursorPage<ConversationSummaryDto>> listLoader;
    private final AsyncViewLoader<String, MessageWindowResponse> historyLoader;
    private final AsyncViewLoader<String, UserMessageSearch.Result> searchLoader;
    private UserMessageSearch searchOperation;
    private long searchGeneration;
    private final Label searchStatus = new Label();
    private UserMessageSearch.Result lastSearchResult;
    private boolean searchBusy;
    private String searchError;
    private final UiTaskScope tasks = new UiTaskScope();
    private final Consumer<SocketEvent<JsonNode>> listener = event -> Platform.runLater(() -> onEvent(event));
    private final JsonMapper mapper = JsonMapper.builder().build();
    private UUID selected;
    private UUID selectAfterRefresh;
    private UUID highlightedMessage;
    private String nextConversationCursor;
    private String nextHistoryCursor;
    private String newerHistoryCursor;
    private String nextSearchCursor;
    private String searchedText;
    private boolean active;
    private boolean historyBusy;
    private boolean mutating;
    private boolean permissionDenied;
    private boolean viewingSearchResults;
    private boolean newMessagesPending;
    private boolean refreshingList;
    private boolean updatingConversations;
    private HistoryLoad historyLoad = HistoryLoad.LATEST;
    private double oldHeight;
    private double oldScroll;

    @SuppressWarnings("unchecked") // FXML stores the ListView without its generic item type.
    public DirectChatWorkspace(UserChatService service, ViewNavigator navigator, BorderPane workspace) {
        this.workspace = workspace;
        sidebar = node(workspace, "conversationSidebar", VBox.class);
        chat = node(workspace, "selectedWorkspace", BorderPane.class);
        emptyWorkspace = node(workspace, "emptyWorkspace", VBox.class);
        conversations = node(workspace, "conversationItems", ListView.class);
        conversationFilter = node(workspace, "conversationFilter", TextField.class);
        unreadFilter = node(workspace, "unreadFilter", ToggleButton.class);
        groupFilter = node(workspace, "groupFilter", ToggleButton.class);
        filterBar = node(workspace, "filterBar", HBox.class);
        globalSearch = node(workspace, "globalSearch", ScrollPane.class);
        globalResults = (VBox) globalSearch.getContent();
        globalResults.setId("globalResults");
        scroll = node(chat, "historyScroll", ScrollPane.class);
        rows = (VBox) scroll.getContent();
        draft = node(chat, "draftField", TextArea.class);
        title = node(chat, "conversationTitle", Label.class);
        status = node(chat, "conversationStatus", Label.class);
        avatar = node(chat, "conversationAvatar", ConversationAvatar.class);
        send = node(chat, "sendMessage", Button.class);
        aiButton = node(chat, "aiAssistantButton", Button.class);
        infoButton = node(chat, "conversationInfo", Button.class);
        historyArea = (VBox) chat.getCenter();
        var historyStack = (StackPane) scroll.getParent();
        historyStack.getChildren().clear();
        historyPane = new StateContentPane(scroll, new MessageHistorySkeleton());
        historyStack.getChildren().setAll(historyPane);
        int listIndex = sidebar.getChildren().indexOf(conversations);
        sidebar.getChildren().remove(conversations);
        listPane = new StateContentPane(conversations, new ConversationListSkeleton());
        VBox.setVgrow(listPane, Priority.ALWAYS);
        listPane.setMinHeight(0);
        sidebar.getChildren().add(listIndex, listPane);
        groupStatus = status;
        groupInfo = infoButton;
        deleteSelected = node(chat, "deleteSelectedButton", Button.class);
        normalHeader = node(chat, "normalHeader", HBox.class);
        selectionHeader = node(chat, "selectionHeader", HBox.class);
        composer = node(chat, "composer", HBox.class);
        selectionActionBar = node(chat, "selectionActionBar", HBox.class);
        selectionCount = node(chat, "selectionCountLabel", Label.class);

        this.service = Objects.requireNonNull(service);
        this.navigator = navigator;
        this.reportCatalog = new LiveConversationCatalog(
                () -> service.session().sessionInfo().map(info -> info.user().id()).orElse(null),
                () -> service.session().sessionInfo().map(info -> info.user().fullName()).orElse("Bạn"),
                summaries::values,
                () -> selected,
                messages::values,
                service::searchableText,
                this::reportUserDisplayName);
        listLoader = new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null), page -> false,
                this::onConversations);
        historyLoader = new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null), page -> false,
                this::onHistory);
        searchLoader = new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null), page -> false,
                this::onSearch);
        groupLoader = new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null), group -> false,
                this::onGroup);
        buildSidebar();
        buildChat();
    }

    private static <T extends Node> T node(javafx.scene.Parent root, String id, Class<T> type) {
        return type.cast(Objects.requireNonNull(root.lookup("#" + id), "Missing FXML node: " + id));
    }

    private static Button iconButton(String id, String icon, String tooltip) {
        var glyph = new FontIcon(icon);
        glyph.setIconSize(16);
        var button = new Button(null, glyph);
        button.setId(id);
        button.getStyleClass().add("chat-icon-btn");
        button.setAccessibleText(tooltip);
        button.setTooltip(new Tooltip(tooltip));
        return button;
    }

    private void showPeerDialog() {
        peerDialog = new Dialog<>();
        peerDialog.setTitle("Cuộc trò chuyện mới");
        peerDialog.initOwner(workspace.getScene().getWindow());
        peerDialog.initModality(Modality.WINDOW_MODAL);
        var dialogHeading = new Label("Bắt đầu trò chuyện");
        dialogHeading.getStyleClass().add("chat-heading");
        var field = new TextField();
        field.setId("directPeerUsername");
        field.setPromptText("Ví dụ: user02");
        field.setAccessibleText("Tên đăng nhập");
        var usernameLabel = new Label("Tên đăng nhập");
        usernameLabel.getStyleClass().add("chat-result-title");
        usernameLabel.setLabelFor(field);
        var errorLabel = new Label();
        errorLabel.setId("directPeerError");
        errorLabel.setWrapText(true);
        errorLabel.getStyleClass().add("chat-field-error");
        errorLabel.visibleProperty().bind(errorLabel.textProperty().isNotEmpty());
        errorLabel.managedProperty().bind(errorLabel.visibleProperty());
        field.textProperty().addListener((obs, old, value) -> errorLabel.setText(""));
        var fieldGroup = new VBox(8, usernameLabel, field);
        var body = new VBox(16, dialogHeading, fieldGroup, errorLabel);
        body.setPadding(new Insets(20, 24, 16, 24));
        body.setPrefWidth(360);
        var pane = peerDialog.getDialogPane();
        navigator.themes().apply(pane);
        pane.getStylesheets().addAll(UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css").toExternalForm(),
                UserApplication.class.getResource("/com/chatsystem/user/css/chat.css").toExternalForm());
        pane.getStyleClass().add("chat-group-dialog");
        pane.setContent(body);
        var cancel = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        var open = new ButtonType("Mở chat", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(cancel, open);
        var cancelButton = (Button) pane.lookupButton(cancel);
        cancelButton.getStyleClass().add("chat-dialog-cancel");
        ButtonBar.setButtonUniformSize(cancelButton, false);
        var submit = (Button) pane.lookupButton(open);
        submit.setId("openDirectChat");
        submit.getStyleClass().add("chat-primary");
        ButtonBar.setButtonUniformSize(submit, false);
        submit.disableProperty().bind(field.textProperty().isEmpty());
        submit.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            errorLabel.setText("");
            openPeer(null, field.getText().strip(), errorLabel::setText);
        });
        field.setOnAction(event -> submit.fire());
        peerDialog.show();
        Platform.runLater(field::requestFocus);
    }

    private void showConversation() {
        emptyWorkspace.setVisible(selected == null);
        chat.setVisible(selected != null);
        if (selected == null) return;
        var summary = summaries.get(selected);
        if (summary == null) return;
        boolean encrypted = summary.encrypted();
        boolean online = summary.peerPresence() == com.chatsystem.common.domain.PresenceStatus.ONLINE;
        avatar.show(summary.title(), encrypted, online);
        status.setText(encrypted ? summary.memberCount() + " thành viên · Mã hóa đầu cuối" : online ? "Đang hoạt động" : "Ngoại tuyến");
        status.setGraphic(ConversationAvatar.statusGraphic(encrypted, online));
    }


    public void enter() {
        active = true; showConversation();
        service.addListener(listener);
        refreshConversations(null);
        tasks.track(service.connect()).whenComplete((value, error) -> Platform.runLater(() -> {
            if (active && error != null) showError("Chưa kết nối được chat realtime. Đang thử kết nối lại.");
        }));
    }

    public void leave() {
        resetTyping();
        typing.clear();
        refreshTyping();
        active = false;
        updatesDuringLoad.clear();
        newMessagesPending = false;
        searchDebounce.stop();
        navigator.closePopover();
        closeReactionPicker();
        service.removeListener(listener);
        if (peerDialog != null) peerDialog.close();
        tasks.cancelAll();
        listLoader.reset();
        historyLoader.reset();
        resetGlobalSearch();
        groupLoader.reset();
        listPane.apply(ViewLoadState.empty());
        historyPane.apply(ViewLoadState.empty());
        conversationFilter.clear();
        globalResults.getChildren().clear();
        setGlobalSearchVisible(false);
        messages.clear();
        retryRequests.clear();
        summaries.clear();
        selectedMessageIds.clear();
        searchHits.clear();
        draft.clear(); selected = null; selectAfterRefresh = null; showConversation();
    }

    private void buildSidebar() {
        conversations.setCellFactory(list -> ConversationCell.live(this::isConversationTyping));
        conversations.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
            if (!updatingConversations && row != null && !row.id().equals(selected)) select(row.id());
        });
        conversationFilter.setPromptText("Tìm người, nhóm, tin nhắn");
        conversationFilter.textProperty().addListener((obs, old, value) -> scheduleGlobalSearch(value));
        conversationFilter.setOnAction(event -> {
            searchDebounce.stop();
            startGlobalSearch(conversationFilter.getText());
        });
        conversationFilter.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE && !conversationFilter.getText().isEmpty()) {
                conversationFilter.clear();
                event.consume();
            }
        });
        searchDebounce.setOnFinished(event -> startGlobalSearch(conversationFilter.getText()));
        unreadFilter.setOnAction(event -> renderConversations());
        allFilter = node(workspace, "allFilter", ToggleButton.class); allFilter.setSelected(true);
        allFilter.setOnAction(event -> renderConversations());
        groupFilter.setOnAction(event -> renderConversations());
        groupFilter.setVisible(true);
        groupFilter.managedProperty().bind(groupFilter.visibleProperty());
        var header = (HBox) node(workspace, "createGroup", Button.class).getParent();
        var create = node(workspace, "createGroup", Button.class);
        create.setOnAction(event -> navigator.showModal(UserViews.CREATE_GROUP,
                new GroupFormController.Input(GroupFormController.Mode.CREATE, "", group -> {
                    if (!active) return; cacheGroup(group); select(group.id()); renderConversations(); refreshConversations(null);
                })));
        var direct = iconButton("newDirectChat", "fth-edit", "Cuộc trò chuyện mới");
        direct.setOnAction(event -> showPeerDialog()); header.getChildren().add(direct);
        var refresh = iconButton("refreshConversations", "fth-refresh-cw", "Làm mới hội thoại");
        refresh.setOnAction(event -> { refreshConversations(null); if (selected != null) loadLatest(); });
        moreConversations.setId("moreConversations"); moreConversations.getStyleClass().add("chat-outline");
        moreConversations.setOnAction(event -> refreshConversations(nextConversationCursor));
        moreConversations.managedProperty().bind(moreConversations.visibleProperty());
        moreConversations.visibleProperty().bind(moreConversations.disabledProperty().not());
        moreConversations.setDisable(true);
        footer = new HBox(8, refresh, moreConversations); footer.setAlignment(Pos.CENTER_LEFT); footer.setPadding(new Insets(8,16,8,16));
        footer.managedProperty().bind(footer.visibleProperty());
        listPane.managedProperty().bind(listPane.visibleProperty());
        sidebar.getChildren().add(footer);
        setGlobalSearchVisible(false);
        searchStatus.setId("messageSearchStatus");
        searchStatus.setWrapText(true);
        searchStatus.getStyleClass().add("chat-caption");
        searchStatus.setMinHeight(Region.USE_PREF_SIZE);
        searchStatus.setMaxWidth(Double.MAX_VALUE);
        moreResults.setId("moreSearchResults");
        moreResults.getStyleClass().add("chat-outline");
        moreResults.setMaxWidth(Double.MAX_VALUE);
        moreResults.setDisable(true);
        moreResults.setOnAction(event -> loadSearch(nextSearchCursor));
        moreResults.managedProperty().bind(moreResults.visibleProperty());
        moreResults.visibleProperty().bind(moreResults.disabledProperty().not());
        for (var button : emptyWorkspace.lookupAll(".button")) if (button instanceof Button b) {
            b.setText("Bắt đầu trò chuyện"); b.setOnAction(event -> showPeerDialog());
        }
    }

    private void buildChat() {
        feedback.setId("chatFeedback"); feedback.setWrapText(true); feedback.getStyleClass().add("chat-caption");
        feedback.managedProperty().bind(feedback.visibleProperty());
        feedback.visibleProperty().bind(feedback.textProperty().isNotEmpty());
        older.setId("loadOlderMessages"); older.getStyleClass().add("chat-outline"); older.setDisable(true);
        older.setOnAction(event -> loadPage(HistoryLoad.OLDER));
        var paging = new FlowPane(8, 8, older, newer);
        var notice = node(chat, "historyNotice", VBox.class);
        notice.getChildren().setAll(feedback, paging, olderStatus);
        var historyStack = (StackPane) historyPane.getParent();
        var latestIcon = new FontIcon("fth-arrow-down");
        latestIcon.setIconSize(16);
        latest.setGraphic(latestIcon);
        latest.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        latest.setAccessibleText("Cuộn xuống tin nhắn gần nhất");
        latest.setTooltip(new Tooltip("Cuộn xuống tin nhắn gần nhất"));
        newMessagesAlert.setId("newMessagesAlert");
        newMessagesAlert.getStyleClass().add("chat-info-role-badge");
        newMessagesAlert.setMouseTransparent(true);
        newMessagesAlert.setFocusTraversable(false);
        newMessagesAlert.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        newMessagesAlert.managedProperty().bind(newMessagesAlert.visibleProperty());
        StackPane.setAlignment(latest, Pos.BOTTOM_CENTER);
        StackPane.setMargin(latest, new Insets(0, 0, 16, 0));
        StackPane.setAlignment(newMessagesAlert, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(newMessagesAlert, new Insets(0, 20, 16, 0));
        historyStack.getChildren().addAll(newMessagesAlert, latest);
        historyPane.setEmptyState("Chưa có tin nhắn", "Gửi lời chào để bắt đầu cuộc trò chuyện.");
        historyPane.setOnRetry(() -> loadLatest());
        historyPane.apply(ViewLoadState.empty());
        draft.setDisable(true);
        typingIdle.setOnFinished(event -> stopTyping());
        typingExpiry.setOnFinished(event -> refreshTyping());
        draft.disabledProperty().addListener((obs, old, disabled) -> {
            if (disabled) stopTyping();
        });
        draft.textProperty().addListener((obs, old, value) -> {
            navigator.closePopover();
            closeReactionPicker();
            updateActions();
            if (!active || selected == null || draft.isDisabled() || value.isBlank()) {
                stopTyping();
                return;
            }
            long now = System.nanoTime();
            if (typingConversation == null || now - lastTypingNanos >= TYPING_REFRESH_NANOS) {
                typingConversation = selected;
                lastTypingNanos = now;
                service.sendTyping(selected, true);
            }
            typingIdle.playFromStart();
        });
        draft.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !event.isShiftDown()) { event.consume(); sendDraft(); }
        });
        send.setOnAction(event -> sendDraft());
        aiButton.setOnAction(event -> openAssistant(
                draft.getText().isBlank() ? AiAssistMode.RECOMMEND : AiAssistMode.REFINE, aiButton));
        infoButton.setOnAction(event -> showConversationInfo());

        newer.setId("loadNewerMessages"); latest.setId("loadLatestMessages");
        newer.getStyleClass().add("chat-outline"); latest.getStyleClass().add("chat-latest-btn");
        newer.setOnAction(event -> loadPage(HistoryLoad.NEWER)); latest.setOnAction(event -> loadLatest());
        older.managedProperty().bind(older.visibleProperty()); older.visibleProperty().bind(older.disabledProperty().not());
        newer.managedProperty().bind(newer.visibleProperty()); newer.visibleProperty().bind(newer.disabledProperty().not());
        latest.managedProperty().bind(latest.visibleProperty());
        scroll.vvalueProperty().addListener((obs, old, value) -> {
            updateLatestVisibility();
            if (value.doubleValue() > old.doubleValue() && atLatest()) {
                if (newMessagesPending) loadLatest();
                else readLatestIncoming();
            }
        });
        scroll.viewportBoundsProperty().addListener((obs, old, value) -> updateLatestVisibility());
        rows.layoutBoundsProperty().addListener((obs, old, value) -> updateLatestVisibility());
        deleteSelected.setId("deleteSelectedMessages");
        deleteSelected.setOnAction(event -> confirmDelete(List.copyOf(selectedMessageIds)));
        node(chat, "exitSelectionMode", Button.class).setOnAction(event -> exitSelection());
        node(chat, "selectionCancelButton", Button.class).setOnAction(event -> exitSelection());
        workspace.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
            if (selectionMode && event.getCode() == KeyCode.ESCAPE) { exitSelection(); event.consume(); }
        });
        updateActions();
        showConversation();
    }

    private List<AiAssistContextMessageDto> aiContext() {
        UUID user = service.session().sessionInfo().map(info -> info.user().id()).orElse(null);
        return messages.values().stream()
                .filter(message -> message.conversationId().equals(selected) && message.recalledAt() == null
                        && message.state().isAcceptedByServer())
                .sorted(Comparator.comparing(MessageDto::createdAt).thenComparing(message -> message.id().toString()).reversed())
                .flatMap(message -> service.searchableText(message).filter(text -> !text.isBlank())
                        .map(text -> new AiAssistContextMessageDto(senderName(message.senderUserId(), user), message.createdAt(), text)).stream())
                .limit(50).toList().reversed();
    }

    private void openAssistant(AiAssistMode mode, Button anchor) {
        if (!active || selected == null || draft.isDisabled()) return;
        UUID conversation = selected;
        String originalDraft = draft.getText();
        var context = aiContext();
        if (mode == AiAssistMode.REFINE && originalDraft.isBlank()) { showError("Nhập bản nháp để viết lại."); return; }
        if (mode == AiAssistMode.RECOMMEND && context.isEmpty()) { showError("Chưa có ngữ cảnh hợp lệ để gợi ý."); return; }
        var request = new AiAssistRequest(conversation, mode, originalDraft, context);
        var session = service.session().sessionToken().orElse(null);
        java.util.function.BooleanSupplier current = () -> active && conversation.equals(selected)
                && originalDraft.equals(draft.getText()) && Objects.equals(session, service.session().sessionToken().orElse(null))
                && !draft.isDisabled();
        var input = new UserViewInputs.AiAssistant(conversation.toString(), UserViewInputs.AiMode.valueOf(mode.name()),
                originalDraft, suggestion -> {
                    if (!current.getAsBoolean()) return;
                    draft.setText(suggestion); draft.requestFocus(); draft.positionCaret(suggestion.length());
                }, () -> tasks.track(service.aiAssist(request)).whenComplete((value, error) -> Platform.runLater(() -> {
                    if (error == null || !current.getAsBoolean()) return;
                    var failure = LoadFailure.fromThrowable(error);
                    if (failure.isSessionExpired() || failure.isPermissionDenied()) showFailure(error);
                })), current);
        var popup = navigator.showPopover(UserViews.AI_ASSISTANT, anchor, input, assistant -> {
            assistant.setArrowLocation(Popover.ArrowLocation.BOTTOM_RIGHT);
            assistant.setArrowSize(0); assistant.setCornerRadius(12);
            assistant.setHeaderAlwaysVisible(false); assistant.setCloseButtonEnabled(false);
            assistant.getStyleClass().add("chat-ai-popup");
            var pane = (Region) assistant.getContentNode();
            navigator.getRoot().layout();
            var insets = composer.getInsets();
            pane.setPrefWidth(Math.min(pane.getPrefWidth(), composer.getWidth() - insets.getLeft() - insets.getRight()));
            assistant.getRoot().getStylesheets().addAll(pane.getStylesheets());
        });
        popup.getRoot().applyCss(); popup.getRoot().layout();
        var bounds = composer.localToScreen(composer.getLayoutBounds());
        double right = bounds.getMaxX() - composer.getInsets().getRight();
        popup.setAnchorLocation(AnchorLocation.WINDOW_BOTTOM_RIGHT);
        popup.setAnchorY(bounds.getMinY() - 8); popup.setAnchorX(right);
        Platform.runLater(() -> { if (popup.isShowing()) popup.setAnchorX(right); });
    }

    private void showConversationInfo() {
        var summary = summaries.get(selected);
        if (summary == null) return;
        infoButton.getTooltip().hide();
        UUID conversation = summary.id();
        navigator.showDrawer(UserViews.CONVERSATION_INFO, new UserViewInputs.Conversation(summary,
                () -> { if (active && conversation.equals(selected)) confirmClear(); },
                () -> {},
                () -> {
                    if (!active || !conversation.equals(selected)) return;
                    navigator.closeDrawer();
                    selectionMode = true;
                    updateActions();
                    renderMessages(false);
                },
                () -> {
                    if (active && conversation.equals(selected)) openSpamReport(List.of());
                },
                messageId -> {
                    if (active && conversation.equals(selected)) revealMessageInSelected(messageId);
                }), true);
    }

    private String reportUserDisplayName(UUID userId) {
        if (userId == null) return "Thành viên";
        var self = service.session().sessionInfo().map(info -> info.user()).orElse(null);
        if (self != null && userId.equals(self.id())) return self.fullName();
        String groupMember = groupMemberNames.get(userId);
        if (groupMember != null && !groupMember.isBlank()) return groupMember;
        var summary = selected == null ? null : summaries.get(selected);
        if (summary != null && summary.type() == ConversationType.DIRECT && userId.equals(summary.peerUserId())) {
            return summary.title();
        }
        return selectedGroup ? "Thành viên cũ" : title.getText();
    }

    private void openSpamReport(List<String> preselectedMessageIds) {
        var summary = selected == null ? null : summaries.get(selected);
        if (!active || summary == null) return;
        navigator.showModal(UserViews.REPORT_SPAM,
                new SpamReportController.ReportContext(summary.id().toString(), summary.title(),
                        reportCatalog, preselectedMessageIds),
                true);
    }

    public void openPeer(UUID peerId, String username) {
        openPeer(peerId, username, this::showError);
    }

    private void openPeer(UUID peerId, String username, Consumer<String> onError) {
        if (peerId == null && (username == null || username.isBlank())) { onError.accept("Nhập username người nhận."); return; }
        tasks.track(service.openDirect(peerId, username)).whenComplete((id, error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error != null) {
                var failure = LoadFailure.fromThrowable(error);
                // Opening another peer does not revoke access to the selected conversation.
                if (failure.isSessionExpired()) showFailure(error);
                else onError.accept(failure.message());
                return;
            }
            if (peerDialog != null) peerDialog.close();
            selectAfterRefresh = id;
            refreshConversations(null);
        }));
    }

    private void refreshConversations(String cursor) {
        if (!active) return;
        refreshingList = true;
        listLoader.load(Objects.toString(cursor, "first"), () -> service.conversations(cursor));
    }

    private void onConversations(ViewLoadState<CursorPage<ConversationSummaryDto>> state) {
        if (!active) return;
        listPane.apply(state);
        if (state.failure() != null) { refreshingList = false; showFailure(state.failure().cause()); }
        if (state.data() == null || state.refreshing()) return;
        refreshingList = false;
        state.data().items().forEach(row -> summaries.put(row.id(), row));
        nextConversationCursor = state.data().nextCursor();
        moreConversations.setDisable(!state.data().hasMore());
        renderConversations();
        if (summaries.isEmpty()) listPane.apply(ViewLoadState.empty());
        if (selectAfterRefresh != null && summaries.containsKey(selectAfterRefresh)) {
            var row = summaries.get(selectAfterRefresh);
            selectAfterRefresh = null;
            if (!conversations.getItems().contains(row)) {
                if (unreadFilter.isSelected() || (!row.encrypted() && groupFilter.isSelected())) {
                    allFilter.setSelected(true);
                }
                if (!conversationFilter.getText().isEmpty()) {
                    conversationFilter.clear();
                }
                renderConversations();
            }
            conversations.getSelectionModel().select(row);
            if (!row.id().equals(selected)) {
                select(row.id());
            }
        }
    }

    private void renderConversations() {
        var items = summaries.values().stream()
                .filter(row -> !groupFilter.isSelected() || row.encrypted())
                .filter(row -> !unreadFilter.isSelected() || row.unreadCount() > 0)
                .sorted(Comparator.comparing((ConversationSummaryDto row) ->
                        row.lastMessageAt() == null ? row.createdAt() : row.lastMessageAt()).reversed()
                        .thenComparing(ConversationSummaryDto::id)).toList();
        updatingConversations = true;
        try {
            conversations.getItems().setAll(items);
            var current = items.stream().filter(row -> row.id().equals(selected)).findFirst();
            if (current.isPresent()) conversations.getSelectionModel().select(current.get());
            else conversations.getSelectionModel().clearSelection();
        } finally {
            updatingConversations = false;
        }
        if (searchedText != null) {
            renderGlobalSearch();
        }
    }

    private void select(UUID conversation) {
        resetTyping();
        selected = conversation;
        lastReadRequest = null;
        newMessagesPending = false;
        permissionDenied = false;
        var summary = summaries.get(conversation);
        selectedGroup = summary != null && summary.type() == ConversationType.GROUP;
        groupMemberNames.clear();
        groupLoader.reset();
        historyLoader.reset();
        navigator.closeDrawer();
        navigator.closePopover();
        closeReactionPicker();
        title.setText(summary == null ? "Hội thoại " + conversation : summary.title());
        messages.clear();
        selectedMessageIds.clear(); selectionMode = false;
        rows.getChildren().clear();
        draft.clear();
        feedback.setText("");
        groupStatus.setText("");
        groupStatus.setVisible(true); groupStatus.setManaged(true);
        updateActions();
        chat.setCenter(historyArea);
        loadLatest();
        showConversation();
    }

    private void loadLatest() {
        if (!active || selected == null) return;
        newMessagesPending = false;
        viewingSearchResults = false;
        highlightedMessage = null;
        if (selectedGroup) {
            refreshGroupDetails();
            return;
        }
        loadLatestHistory();
    }

    private void refreshGroupDetails() {
        groupStatus.setText("Đang tải thông tin nhóm...");
        UUID id = selected;
        groupLoader.load(id, () -> service.groupDetail(id).thenCompose(group ->
                service.prepareGroup(id).thenApply(ready -> group)));
        updateActions();
    }

    private void loadLatestHistory() {
        viewingSearchResults = false;
        highlightedMessage = null;
        messages.entrySet().removeIf(entry -> entry.getValue().state().isAcceptedByServer());
        selectedMessageIds.clear();
        nextHistoryCursor = null;
        newerHistoryCursor = null;
        requestHistory(HistoryLoad.LATEST, () -> service.history(selected, null));
    }

    private void loadPage(HistoryLoad direction) {
        if (!active || selected == null || historyBusy) return;
        String cursor = direction == HistoryLoad.OLDER ? nextHistoryCursor : newerHistoryCursor;
        if (cursor == null) return;
        requestHistory(direction, () -> direction == HistoryLoad.OLDER
                ? service.history(selected, cursor) : service.newerHistory(selected, cursor));
    }

    private void requestHistory(HistoryLoad direction,
            java.util.function.Supplier<java.util.concurrent.CompletableFuture<MessageWindowResponse>> request) {
        updatesDuringLoad.clear();
        historyLoad = direction;
        historyBusy = true;
        oldHeight = rows.getBoundsInLocal().getHeight();
        oldScroll = scroll.getVvalue();
        if (direction == HistoryLoad.OLDER) olderStatus.showLoading();
        updateActions();
        historyLoader.load(selected + ":" + direction, request);
    }

    private void onHistory(ViewLoadState<MessageWindowResponse> state) {
        if (!active) return;
        if (historyLoad != HistoryLoad.OLDER && historyLoad != HistoryLoad.NEWER) {
            if (!state.hasData()) {
                historyReady = false;
                hideTypingRow();
            }
            historyPane.apply(state);
        }
        if (state.failure() != null) {
            historyBusy = false;
            if (historyLoad == HistoryLoad.OLDER) olderStatus.showError(state.failure().message(), () -> loadPage(HistoryLoad.OLDER));
            if (historyLoad == HistoryLoad.ANCHOR && state.failure().httpStatus() == 404) {
                searchHits.remove(highlightedMessage);
                renderGlobalSearch();
                highlightedMessage = null;
            }
            updateActions();
            showFailure(state.failure().cause());
            return;
        }
        if (state.data() == null || state.refreshing()) return;
        historyBusy = false;
        if (historyLoad == HistoryLoad.LATEST) newMessagesPending = false;
        olderStatus.showIdle();
        state.data().items().forEach(this::storeMessage);
        // A receipt or reaction may have arrived after the history query took its snapshot.
        updatesDuringLoad.forEach(this::applyMessageUpdate);
        updatesDuringLoad.clear();
        if (historyLoad != HistoryLoad.NEWER) nextHistoryCursor = state.data().nextCursor();
        if (historyLoad != HistoryLoad.OLDER) {
            newerHistoryCursor = state.data().newerCursor();
        }
        updateActions();
        renderMessages(historyLoad == HistoryLoad.LATEST);
        if (historyLoad == HistoryLoad.LATEST) {
            UUID conversation = selected;
            Platform.runLater(() -> {
                if (Objects.equals(conversation, selected) && atLatest()) readLatestIncoming();
            });
        }
        if (historyLoad == HistoryLoad.OLDER) {
            Platform.runLater(() -> {
                if (active) OlderMessagesHeader.preserveScrollOnPrepend(scroll, oldHeight, oldScroll);
            });
        } else if (historyLoad == HistoryLoad.ANCHOR) {
            revealHighlighted();
        }
    }

    private void setGlobalSearchVisible(boolean searching) {
        globalSearch.setVisible(searching);
        filterBar.setVisible(!searching);
        listPane.setVisible(!searching);
        footer.setVisible(!searching);
    }

    private void scheduleGlobalSearch(String raw) {
        searchDebounce.stop();
        String trimmed = raw == null ? "" : raw.strip();
        if (trimmed.isEmpty()) {
            resetGlobalSearch();
            globalResults.getChildren().clear();
            setGlobalSearchVisible(false);
            if (highlightedMessage == null) {
                viewingSearchResults = false;
                updateActions();
            }
            return;
        }
        setGlobalSearchVisible(true);
        viewingSearchResults = true;
        updateActions();
        if (trimmed.length() > 200) {
            resetGlobalSearch();
            searchStatus.setText("Nhập từ khóa từ 1 đến 200 ký tự");
            renderGlobalSearch();
            return;
        }
        resetGlobalSearch();
        searchBusy = true;
        searchStatus.setText("Đang tìm kiếm");
        renderGlobalSearch();
        searchDebounce.playFromStart();
    }

    private void startGlobalSearch(String raw) {
        searchDebounce.stop();
        if (!active) return;
        String trimmed = raw == null ? "" : raw.strip();
        if (trimmed.isEmpty()) {
            resetGlobalSearch();
            globalResults.getChildren().clear();
            setGlobalSearchVisible(false);
            if (highlightedMessage == null) {
                viewingSearchResults = false;
                updateActions();
            }
            return;
        }
        setGlobalSearchVisible(true);
        viewingSearchResults = true;
        updateActions();
        if (trimmed.length() > 200) {
            resetGlobalSearch();
            searchStatus.setText("Nhập từ khóa từ 1 đến 200 ký tự");
            renderGlobalSearch();
            return;
        }
        resetGlobalSearch();
        searchedText = trimmed;
        loadSearch(null);
    }

    private void resetGlobalSearch() {
        searchGeneration++;
        if (searchOperation != null) {
            searchOperation.close();
            searchOperation = null;
        }
        searchStatus.setText("");
        searchLoader.reset();
        searchedText = null;
        nextSearchCursor = null;
        lastSearchResult = null;
        searchBusy = false;
        searchError = null;
        searchHits.clear();
        moreResults.setDisable(true);
    }

    private void loadSearch(String cursor) {
        if (!active || searchedText == null) return;
        String query = searchedText;
        if (cursor == null || searchOperation == null) {
            if (searchOperation != null) searchOperation.close();
            long generation = ++searchGeneration;
            searchHits.clear();
            nextSearchCursor = null;
            moreResults.setDisable(true);
            searchOperation = service.searchMessages(null, false, query, progress -> Platform.runLater(() -> {
                if (active && generation == searchGeneration && searchBusy) {
                    searchStatus.setText("Đang tìm · Đã kiểm tra " + progress.scannedMessages()
                            + " tin nhóm" + (progress.unavailableGroups() == 0 ? "" : " · " + progress.unavailableGroups() + " nhóm chưa đủ khóa"));
                }
            }));
        }
        searchError = null;
        searchBusy = true;
        renderGlobalSearch();
        var operation = searchOperation;
        searchLoader.load("global:" + query + ":" + cursor, () -> operation.page(cursor));
    }

    private void onSearch(ViewLoadState<UserMessageSearch.Result> state) {
        if (!active) return;
        if (state.failure() != null) {
            searchBusy = false;
            searchError = state.failure().message();
            showFailure(state.failure().cause());
            renderGlobalSearch();
            return;
        }
        if (state.data() == null || state.refreshing()) return;
        searchBusy = false;
        searchError = null;
        var result = state.data();
        lastSearchResult = result;
        result.page().items().forEach(hit -> searchHits.put(hit.messageId(), hit));
        nextSearchCursor = result.page().nextCursor();
        moreResults.setDisable(!result.page().hasMore());
        String incomplete = result.unavailableGroups() == 0 && result.unreadableMessages() == 0 ? ""
                : " · Chưa đủ khóa/nội dung hợp lệ: " + result.unavailableGroups() + " nhóm, " + result.unreadableMessages() + " tin chưa đọc được";
        String scanned = result.scannedMessages() == 0 ? "" : " · Đã kiểm tra " + result.scannedMessages() + " tin nhóm";
        searchStatus.setText(searchHits.size() + " kết quả" + (result.page().hasMore() ? "+" : "") + scanned + incomplete);
        renderGlobalSearch();
    }

    private void renderGlobalSearch() {
        globalResults.getChildren().clear();
        String query = conversationFilter.getText() == null ? "" : conversationFilter.getText().strip();
        if (query.isEmpty()) return;
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        var matchingConversations = summaries.values().stream()
                .filter(row -> row.title().toLowerCase(Locale.ROOT).contains(lowerQuery))
                .sorted(Comparator.comparing((ConversationSummaryDto row) ->
                        row.lastMessageAt() == null ? row.createdAt() : row.lastMessageAt()).reversed()
                        .thenComparing(ConversationSummaryDto::id))
                .toList();
        if (!matchingConversations.isEmpty()) {
            var convHeading = new Label("Hội thoại");
            convHeading.setId("globalConversationHeading");
            convHeading.getStyleClass().add("chat-section-label");
            globalResults.getChildren().add(convHeading);
            for (var summary : matchingConversations) {
                var rowAvatar = new ConversationAvatar();
                boolean online = summary.peerPresence() == PresenceStatus.ONLINE;
                rowAvatar.show(summary.title(), summary.encrypted(), online);
                String meta = summary.encrypted()
                        ? summary.memberCount() + " thành viên · Mã hóa đầu cuối"
                        : online ? "Đang hoạt động" : "Ngoại tuyến";
                var card = new SearchResultCard(summary.title(), meta,
                        summary.lastMessageAt() == null ? summary.createdAt() : summary.lastMessageAt(),
                        rowAvatar, () -> openConversationResult(summary));
                card.setId("global-conv-" + summary.id());
                globalResults.getChildren().add(card);
            }
        }
        var msgHeading = new Label("Tin nhắn");
        msgHeading.setId("globalMessageHeading");
        msgHeading.getStyleClass().add("chat-section-label");
        globalResults.getChildren().addAll(msgHeading, searchStatus);
        if (searchError != null) {
            var errLabel = new Label(searchError);
            errLabel.setWrapText(true);
            errLabel.getStyleClass().add("chat-caption");
            var retry = new Button("Thử lại");
            retry.setAccessibleText("Thử tìm kiếm lại");
            retry.getStyleClass().add("chat-outline");
            retry.setOnAction(event -> loadSearch(searchHits.isEmpty() ? null : nextSearchCursor));
            var feedbackBox = new VBox(8, errLabel, retry);
            feedbackBox.getStyleClass().add("chat-search-feedback");
            globalResults.getChildren().add(feedbackBox);
            return;
        }
        if (searchBusy && searchHits.isEmpty()) {
            globalResults.getChildren().add(new SearchResultsSkeleton(2));
            return;
        }
        if (searchHits.isEmpty()) {
            boolean incomplete = lastSearchResult != null
                    && (lastSearchResult.unavailableGroups() > 0 || lastSearchResult.unreadableMessages() > 0);
            var empty = new Label(incomplete
                    ? "Kết quả chưa đầy đủ. Một số tin nhóm chưa có khóa hoặc chưa thể giải mã."
                    : "Không có tin phù hợp với từ khóa");
            empty.setId("globalSearchEmpty");
            empty.setWrapText(true);
            empty.getStyleClass().add("chat-caption");
            globalResults.getChildren().add(empty);
            return;
        }
        for (var hit : searchHits.values()) {
            var summary = summaries.get(hit.conversationId());
            if (summary == null && searchOperation != null) {
                summary = searchOperation.conversation(hit.conversationId()).orElse(null);
            }
            var card = new SearchResultCard(summary == null ? "Hội thoại" : summary.title(),
                    hit.snippet(), hit.createdAt(), null, () -> openGlobalHit(hit));
            card.setId("global-hit-" + hit.messageId());
            globalResults.getChildren().add(card);
        }
        if (!moreResults.isDisabled()) {
            globalResults.getChildren().add(moreResults);
        }
    }

    private void openConversationResult(ConversationSummaryDto summary) {
        if (!active) return;
        searchDebounce.stop();
        if (!summary.encrypted() && groupFilter.isSelected()) {
            allFilter.setSelected(true);
        }
        conversationFilter.clear();
        if (!summary.id().equals(selected)) {
            select(summary.id());
        }
        renderConversations();
    }

    private void openGlobalHit(MessageSearchHitDto hit) {
        if (hit == null || !active) return;
        if (searchOperation != null) {
            searchOperation.conversation(hit.conversationId()).ifPresent(summary -> summaries.put(summary.id(), summary));
        }
        if (!hit.conversationId().equals(selected)) {
            select(hit.conversationId());
        }
        revealMessageInSelected(hit.messageId());
    }

    private void revealMessageInSelected(UUID messageId) {
        if (messageId == null || !active || selected == null) return;
        viewingSearchResults = true;
        highlightedMessage = messageId;
        messages.clear();
        selectedMessageIds.clear();
        requestHistory(HistoryLoad.ANCHOR, () -> service.aroundMessage(selected, messageId));
    }

    private void revealHighlighted() {
        UUID conversation = selected;
        UUID targetId = highlightedMessage;
        Platform.runLater(() -> {
            if (!active || !Objects.equals(conversation, selected) || !Objects.equals(targetId, highlightedMessage)) return;
            rows.applyCss();
            scroll.layout();
            Node target = rows.lookup("#message-" + targetId);
            if (target == null) return;
            double available = rows.getBoundsInLocal().getHeight() - scroll.getViewportBounds().getHeight();
            double offset = target.getBoundsInParent().getMinY() - scroll.getViewportBounds().getHeight() / 3;
            scroll.setVvalue(available <= 0 ? 0 : Math.clamp(offset / available, 0, 1));
        });
    }

    private void confirmDelete(List<UUID> ids) {
        UUID conversation = selected;
        if (conversation == null || mutating || ids.isEmpty()) return;
        if (!confirm("Xóa " + ids.size() + " tin phía mình?", "Người khác vẫn giữ những tin này")) return;
        mutating = true;
        updateActions();
        tasks.track(service.deleteForSelf(conversation, ids)).whenComplete((result, error) -> Platform.runLater(() -> {
            if (!active) return;
            mutating = false;
            updateActions();
            if (error != null) { showFailure(error); return; }
            applySelfChange(result, false);
        }));
    }

    private void confirmClear() {
        UUID conversation = selected;
        if (conversation == null || mutating) return;
        mutating = true;
        updateActions();
        // Capture the newest visible message before asking for confirmation, even when viewing an old anchor.
        tasks.track(service.history(conversation, null)).whenComplete((page, error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error != null) { mutating = false; updateActions(); showFailure(error); return; }
            if (!conversation.equals(selected) || page.items().isEmpty()) {
                mutating = false; updateActions(); return;
            }
            var through = page.items().getLast();
            if (!confirm("Xóa toàn bộ lịch sử phía mình?", "Chỉ xóa đến mốc vừa tải. Người khác vẫn giữ lịch sử; tin mới hơn vẫn xuất hiện.")) {
                mutating = false; updateActions(); return;
            }
            tasks.track(service.clearHistory(conversation, through.id())).whenComplete((value, failure) -> Platform.runLater(() -> {
                if (!active) return;
                mutating = false;
                updateActions();
                if (failure != null) { showFailure(failure); return; }
                applySelfChange(mapper.valueToTree(Map.of("conversationId", conversation, "throughMessageId", through.id(),
                        "throughCreatedAt", through.createdAt())), true);
            }));
        }));
    }

    private boolean confirm(String header, String text) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "", ButtonType.CANCEL, ButtonType.OK);
        alert.setTitle("Xóa phía mình");
        alert.setHeaderText(null);
        alert.setGraphic(null);
        var pane = alert.getDialogPane();
        navigator.themes().apply(pane);
        pane.getStyleClass().add("chat-message-dialog");
        pane.getStylesheets().addAll(UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css").toExternalForm(),
                UserApplication.class.getResource("/com/chatsystem/user/css/chat.css").toExternalForm());
        pane.setPrefWidth(420);

        var titleLabel = new Label(header);
        titleLabel.getStyleClass().add("chat-message-dialog-title");
        titleLabel.setWrapText(true);
        var headerBox = new HBox(titleLabel);
        headerBox.getStyleClass().add("chat-message-dialog-header");

        var detailLabel = new Label(text);
        detailLabel.getStyleClass().add("chat-message-dialog-detail");
        detailLabel.setWrapText(true);
        var bodyBox = new VBox(detailLabel);
        bodyBox.getStyleClass().add("chat-message-dialog-body");
        pane.setContent(new VBox(headerBox, bodyBox));

        var cancelButton = (Button) pane.lookupButton(ButtonType.CANCEL);
        cancelButton.setText("Hủy");
        cancelButton.getStyleClass().add("chat-outline");
        cancelButton.setDefaultButton(true);
        ButtonBar.setButtonUniformSize(cancelButton, false);

        var confirmButton = (Button) pane.lookupButton(ButtonType.OK);
        confirmButton.setText("Xóa");
        confirmButton.getStyleClass().add("chat-danger-solid");
        confirmButton.setDefaultButton(false);
        ButtonBar.setButtonUniformSize(confirmButton, false);

        if (chat.getScene() != null) alert.initOwner(chat.getScene().getWindow());
        alert.setOnShown(event -> Platform.runLater(cancelButton::requestFocus));
        return alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private void applySelfChange(JsonNode payload, boolean clear) {
        UUID conversation = UUID.fromString(payload.get("conversationId").asString());
        if (conversation.equals(selected)) {
            navigator.closePopover();
            if (!clear) {
                payload.get("messageIds").forEach(value -> {
                    UUID id = UUID.fromString(value.asString());
                    messages.remove(id);
                    retryRequests.remove(id);
                });
            }
            historyLoader.reset();
            loadLatest();
        }
        // Remove stale previews before the refreshed page arrives, including conversations outside page one.
        summaries.remove(conversation);
        listLoader.reset();
        renderConversations();
        refreshConversations(null);
        if (searchedText != null) {
            searchLoader.reset();
            searchHits.clear();
            nextSearchCursor = null;
            moreResults.setDisable(true);
            loadSearch(null);
        }
    }

    private void storeMessage(MessageDto message) {
        messages.put(message.id(), message);
    }

    private void sendDraft() {
        stopTyping();
        if (selected == null || (selectedGroup && !service.groupReady(selected)) || draft.getText().isBlank()) return;
        var request = new SendMessageRequest(UUID.randomUUID(), selected, draft.getText(), null, null);
        draft.clear();
        sendRequest(request);
    }

    private void sendRequest(SendMessageRequest request) {
        retryRequests.put(request.messageId(), request);
        UUID sender = service.session().sessionInfo().orElseThrow().user().id();
        storeMessage(new MessageDto(request.messageId(), request.conversationId(), sender, Instant.now(),
                request.contentPlain(), null, null, null, MessageDeliveryState.PENDING));
        renderMessages(true);
        tasks.track(selectedGroup ? service.sendGroup(request) : service.send(request)).whenComplete((message, error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error == null) retryRequests.remove(request.messageId());
            if (!request.conversationId().equals(selected)) return;
            if (error == null) {
                // An ACK can arrive after deletion on another session. Reload DB rather than restoring its old payload.
                messages.remove(request.messageId());
                if (selectedGroup) loadLatestHistory();
                else loadLatest();
                refreshConversations(null);
            } else {
                var previous = messages.get(request.messageId());
                if (previous != null && !previous.state().isAcceptedByServer()) {
                    storeMessage(new MessageDto(previous.id(), previous.conversationId(), previous.senderUserId(),
                            previous.createdAt(), previous.contentPlain(), null, null, null, MessageDeliveryState.FAILED));
                }
                showFailure(error);
            }
            renderMessages(!viewingSearchResults);
        }));
    }

    private void renderMessages(boolean bottom) {
        UUID user = service.session().sessionInfo().orElseThrow().user().id();
        rows.getChildren().clear();
        messages.values().stream().sorted(MESSAGE_ORDER)
                .forEach(message -> rows.getChildren().add(messageRow(message, user)));
        historyReady = true;
        updateTypingRow(false);
        applyHistoryContent();
        if (bottom) scrollToBottom();
    }

    private void applyHistoryContent() {
        historyPane.apply(rows.getChildren().isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(messages));
    }

    private void scrollToBottom() {
        UUID conversation = selected;
        Platform.runLater(() -> {
            if (!active || viewingSearchResults || !Objects.equals(conversation, selected)) return;
            workspace.applyCss();
            workspace.layout();
            scroll.setVvalue(scroll.getVmax());
        });
    }

    private void stopTyping() {
        typingIdle.stop();
        if (typingConversation != null) service.sendTyping(typingConversation, false);
        typingConversation = null;
    }

    private void resetTyping() {
        stopTyping();
        historyReady = false;
        hideTypingRow();
    }

    private void hideTypingRow() {
        typingRow.stop();
        rows.getChildren().remove(typingRow);
    }

    private boolean isConversationTyping(UUID id) {
        return sidebarTyping.contains(id);
    }

    private void refreshTyping() {
        Instant now = Instant.now();
        typingExpiry.stop();
        typing.expire(now).ifPresent(next -> {
            long delay = java.time.Duration.between(now, next).toMillis();
            typingExpiry.setDuration(Duration.millis(Math.max(1, delay)));
            typingExpiry.playFromStart();
        });
        var ids = typing.conversationIds();
        if (!ids.equals(sidebarTyping)) {
            sidebarTyping = ids;
            conversations.refresh();
        }
        if (active && selected != null && historyReady) updateTypingRow(true);
    }

    private void updateTypingRow(boolean liveUpdate) {
        List<String> names = permissionDenied ? List.of() : typing.names(selected);
        boolean attached = typingRow.getParent() == rows;
        if (names.isEmpty()) {
            if (!attached) return;
            hideTypingRow();
        } else {
            typingRow.showTypists(names, selectedGroup);
            if (attached) return;
            boolean follow = liveUpdate && !viewingSearchResults && !isHistoryScrolledUp();
            rows.getChildren().add(typingRow);
            typingRow.start();
            if (follow) scrollToBottom();
        }
        if (liveUpdate && messages.isEmpty()) applyHistoryContent();
    }

    /** The FX thread owns the tracker. Refreshes keep the original order of typists. */
    static final class TypingTracker {
        private record Key(UUID conversation, UUID user) {}
        private final Map<Key, SocketTypingChangedPayload> people = new LinkedHashMap<>();

        void update(SocketTypingChangedPayload event, UUID self) {
            if (event.userId().equals(self)) return;
            var key = new Key(event.conversationId(), event.userId());
            if (event.typing()) people.put(key, event);
            else people.remove(key);
        }

        boolean messageCreated(UUID conversation, UUID sender) {
            return people.remove(new Key(conversation, sender)) != null;
        }

        void clear(UUID conversation) { people.keySet().removeIf(key -> key.conversation().equals(conversation)); }
        void clear() { people.clear(); }

        Optional<Instant> expire(Instant now) {
            people.values().removeIf(event -> !event.expiresAt().isAfter(now));
            return people.values().stream().map(SocketTypingChangedPayload::expiresAt).min(Instant::compareTo);
        }

        Set<UUID> conversationIds() {
            Set<UUID> ids = new HashSet<>();
            people.keySet().forEach(key -> ids.add(key.conversation()));
            return ids;
        }

        List<String> names(UUID conversation) {
            return people.values().stream().filter(p -> p.conversationId().equals(conversation))
                    .map(SocketTypingChangedPayload::fullName).toList();
        }
    }

    private String senderName(UUID sender, UUID user) {
        if (Objects.equals(user, sender)) return "Bạn";
        return groupMemberNames.getOrDefault(sender, selectedGroup ? "Thành viên cũ" : title.getText());
    }

    private Node messageRow(MessageDto message, UUID user) {
        String sender = senderName(message.senderUserId(), user);
        var display = new ChatMessageRow.Message(message.id().toString(), Objects.toString(service.messageText(message), "Tin đã thu hồi"), message.createdAt(), message.state());
        boolean canReact = message.state().isAcceptedByServer() && message.recalledAt() == null && !permissionDenied;
        var row = new ChatMessageRow(display, sender, user.equals(message.senderUserId()),
                button -> messageMenu(button, message), selectionMode && message.state().isAcceptedByServer(),
                selectedMessageIds.contains(message.id()), checked -> {
                    if (checked && selectedMessageIds.size() >= 50) {
                        showError("Chỉ chọn tối đa 50 tin.");
                        renderMessages(false);
                        return;
                    }
                    if (checked) selectedMessageIds.add(message.id());
                    else selectedMessageIds.remove(message.id());
                    updateActions();
                }, message.reactions(), emoji -> toggleReaction(message, emoji),
                canReact ? button -> showReactionPicker(button, message) : null);
        row.setId("message-" + message.id());
        if (message.id().equals(highlightedMessage)) row.getStyleClass().add("chat-search-highlight");
        var check = row.lookup(".chat-message-checkbox"); if (check != null) check.setId("select-message-" + message.id());
        var retry = retryRequests.get(message.id());
        if (message.state() == MessageDeliveryState.FAILED && retry != null) {
            row.setRetryAction(() -> sendRequest(retry));
        }
        return row;
    }

    private void exitSelection() {
        selectionMode = false; selectedMessageIds.clear(); updateActions(); renderMessages(false);
    }

    private void closeReactionPicker() {
        if (reactionPicker != null) {
            reactionPicker.hide();
            reactionPicker = null;
        }
    }

    private void showReactionPicker(Button anchor, MessageDto message) {
        closeReactionPicker();
        if (!active || permissionDenied || !message.conversationId().equals(selected) || anchor.getScene() == null) return;
        var picker = new Popup();
        picker.setAutoHide(true);
        var options = new HBox(2);
        options.setAlignment(Pos.CENTER);
        navigator.themes().apply(options);
        options.getStylesheets().addAll(
                UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css").toExternalForm(),
                UserApplication.class.getResource("/com/chatsystem/user/css/chat.css").toExternalForm());
        options.getStyleClass().add("chat-reaction-picker");
        for (String emoji : List.of("❤️", "😂", "😮", "😢", "😡", "👍")) {
            Button option = new Button();
            option.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            option.setGraphic(ChatMessageRow.reactionGraphic(emoji, 17));
            option.setFocusTraversable(false);
            option.getStyleClass().add("chat-reaction-option");
            if (message.reactions().stream().anyMatch(r -> r.emoji().equals(emoji) && r.reactedByMe())) {
                option.getStyleClass().add("is-reacted");
            }
            option.setAccessibleText("Thả cảm xúc " + emoji);
            option.setOnAction(event -> {
                closeReactionPicker();
                toggleReaction(message, emoji);
            });
            options.getChildren().add(option);
        }
        picker.getContent().add(options);
        picker.setOnHidden(event -> { if (reactionPicker == picker) reactionPicker = null; });
        options.applyCss();
        options.layout();
        double width = options.prefWidth(-1);
        double height = options.prefHeight(-1);
        var bounds = anchor.localToScreen(anchor.getLayoutBounds());
        var win = anchor.getScene().getWindow();
        double x = Math.max(win.getX() + 12, Math.min(bounds.getCenterX() - width / 2, win.getX() + win.getWidth() - width - 12));
        double y = Math.max(win.getY() + 12, bounds.getMinY() - height - 6);
        reactionPicker = picker;
        picker.show(anchor, x, y);
    }

    private void toggleReaction(MessageDto message, String emoji) {
        if (!active || permissionDenied || !message.conversationId().equals(selected)) return;
        tasks.track(service.toggleReaction(selected, message.id(), emoji)).whenComplete((result, error) -> {
            if (error != null) Platform.runLater(() -> {
                if (active && message.conversationId().equals(selected)) showError(LoadFailure.fromThrowable(error).message());
            });
        });
    }

    private void messageMenu(Button anchor, MessageDto message) {
        closeReactionPicker();
        var choose = new MenuItem("Chọn nhiều tin");
        choose.setOnAction(event -> { selectionMode = true; selectedMessageIds.add(message.id()); updateActions(); renderMessages(false); });
        var remove = new MenuItem("Xóa phía mình"); remove.setOnAction(event -> confirmDelete(List.of(message.id())));
        var menu = new ContextMenu(choose, remove); anchor.setContextMenu(menu);
        menu.getStyleClass().add("chat-message-menu");
        if (!message.state().isAcceptedByServer()) { choose.setDisable(true); remove.setDisable(true); }
        UUID self = service.session().sessionInfo().map(info -> info.user().id()).orElse(null);
        boolean canReport = message.senderUserId() != null
                && !Objects.equals(self, message.senderUserId())
                && message.state().isAcceptedByServer()
                && message.recalledAt() == null
                && message.state() != MessageDeliveryState.RECALLED
                && service.searchableText(message).filter(text -> !text.isEmpty()).isPresent();
        if (canReport) {
            var report = new MenuItem("Báo cáo");
            report.setId("messageActionReport");
            report.setOnAction(event -> openSpamReport(List.of(message.id().toString())));
            menu.getItems().add(report);
        }
        menu.show(anchor, javafx.geometry.Side.BOTTOM, 0, 4);
    }

    private void updateActions() {
        normalHeader.setVisible(!selectionMode); selectionHeader.setVisible(selectionMode);
        composer.setVisible(!selectionMode); selectionActionBar.setVisible(selectionMode);
        selectionCount.setText("Đã chọn " + selectedMessageIds.size() + " tin nhắn");

        older.setDisable(selected == null || historyBusy || nextHistoryCursor == null);
        newer.setDisable(selected == null || historyBusy || newerHistoryCursor == null);
        latest.setDisable(selected == null || historyBusy);
        updateLatestVisibility();
        groupInfo.setDisable(selected == null);
        draft.setDisable(selected == null || permissionDenied || (selectedGroup && !service.groupReady(selected)));
        send.setDisable(draft.isDisabled() || draft.getText().isBlank());
        aiButton.setDisable(draft.isDisabled() || (draft.getText().isBlank() && aiContext().isEmpty()));
        deleteSelected.setText("Xóa phía mình (" + selectedMessageIds.size() + ")");
        deleteSelected.setDisable(mutating || selectedMessageIds.isEmpty());
    }

    private boolean isHistoryScrolledUp() {
        return rows.getLayoutBounds().getHeight() > scroll.getViewportBounds().getHeight() + 1
                && scroll.getVvalue() < scroll.getVmax() - 0.01;
    }

    private void updateLatestVisibility() {
        latest.setVisible(selected != null && (newMessagesPending || newerHistoryCursor != null || isHistoryScrolledUp()));
        newMessagesAlert.setVisible(selected != null && newMessagesPending);
    }

    private boolean atLatest() {
        return active && selected != null && !permissionDenied && !historyBusy && !viewingSearchResults
                && highlightedMessage == null && newerHistoryCursor == null && !isHistoryScrolledUp();
    }

    private void readLatestIncoming() {
        UUID self = service.session().sessionInfo().orElseThrow().user().id();
        messages.values().stream()
                .filter(m -> m.senderUserId() != null && !self.equals(m.senderUserId()) && m.recalledAt() == null)
                .filter(m -> m.state().isAcceptedByServer() && (!selectedGroup || service.searchableText(m).isPresent()))
                .max(MESSAGE_ORDER).ifPresent(message -> {
                    if (message.id().equals(lastReadRequest)) return;
                    lastReadRequest = message.id();
                    service.markRead(selected, message.id()).exceptionally(error -> {
                        Platform.runLater(() -> {
                            if (message.id().equals(lastReadRequest)) lastReadRequest = null;
                        });
                        return null;
                    });
                });
    }

    private void setUnread(UUID conversation, int count) {
        var row = summaries.get(conversation);
        if (row == null || row.unreadCount() == count) return;
        summaries.put(conversation, new ConversationSummaryDto(row.id(), row.type(), row.title(), row.peerUserId(),
                row.peerPresence(), row.encrypted(), count, row.memberCount(), row.lastMessagePreview(),
                row.lastMessageAt(), row.createdAt(), row.closedAt()));
        renderConversations();
    }

    private void applyMessageUpdate(SocketEvent<JsonNode> event) {
        UUID self = service.session().sessionInfo().orElseThrow().user().id();
        if (event.eventType() == SocketEventType.MESSAGE_REACTED) {
            var update = mapper.treeToValue(event.payload(), MessageReactionEventDto.class);
            var message = messages.get(update.messageId());
            if (message != null && message.recalledAt() == null) {
                replaceMessage(message.withReactions(update.forViewer(self)), self);
            }
            return;
        }
        var receipt = mapper.treeToValue(event.payload(), SocketReceiptPayload.class);
        var boundary = receipt.upToMessageId() != null ? messages.get(receipt.upToMessageId())
                : receipt.messageIds().stream().map(messages::get).filter(Objects::nonNull).max(MESSAGE_ORDER).orElse(null);
        if (boundary == null) return;
        for (var message : messages.values()) {
            if (self.equals(message.senderUserId()) && MESSAGE_ORDER.compare(message, boundary) <= 0) {
                var advanced = message.advanceReceipt(receipt.state());
                if (advanced != message) replaceMessage(advanced, self);
            }
        }
    }

    private void replaceMessage(MessageDto updated, UUID self) {
        messages.put(updated.id(), updated);
        for (int i = 0; i < rows.getChildren().size(); i++) {
            if (rows.getChildren().get(i) instanceof ChatMessageRow row
                    && row.messageId().equals(updated.id().toString())) {
                rows.getChildren().set(i, messageRow(updated, self));
                break;
            }
        }
    }

    private void onEvent(SocketEvent<JsonNode> event) {
        if (!active) return;
        if (event.eventType() == SocketEventType.TYPING_CHANGED) {
            final SocketTypingChangedPayload payload;
            try {
                payload = mapper.treeToValue(event.payload(), SocketTypingChangedPayload.class);
            } catch (tools.jackson.core.JacksonException | IllegalArgumentException ignored) {
                return;
            }
            service.session().sessionInfo().ifPresent(info -> typing.update(payload, info.user().id()));
            refreshTyping();
            return;
        }
        if (event.eventType() == SocketEventType.BLOCK_UPDATED) {
            // The recipient's block notification deliberately does not identify the blocker.
            String peer = event.payload().path("userId").asText("");
            for (var summary : summaries.values()) {
                if (summary.type() != ConversationType.DIRECT) continue;
                if (!peer.isEmpty() && !peer.equals(Objects.toString(summary.peerUserId()))) continue;
                if (summary.id().equals(selected)) stopTyping();
                typing.clear(summary.id());
            }
            refreshTyping();
        }
        if (event.eventType() == SocketEventType.SESSION_REVOKED || event.eventType() == SocketEventType.SYSTEM_CLOSE) {
            if (service.session().isAuthenticated() && event.eventType() != SocketEventType.SESSION_REVOKED) return;
            UserApplication.closeChatSession(); navigator.reset(UserViews.SIGN_IN); return;
        }
        if (event.eventType() == SocketEventType.MESSAGE_DELETED_FOR_SELF
                || event.eventType() == SocketEventType.CONVERSATION_CLEARED) {
            applySelfChange(event.payload(), event.eventType() == SocketEventType.CONVERSATION_CLEARED);
        }
        if (event.eventType() == SocketEventType.GROUP_CREATED || event.eventType() == SocketEventType.GROUP_RENAMED
                || event.eventType() == SocketEventType.GROUP_MEMBERS_CHANGED || event.eventType() == SocketEventType.GROUP_ROLE_UPDATED) {
            UUID id = UUID.fromString(event.payload().get("conversationId").asString());
            if (event.eventType() == SocketEventType.GROUP_MEMBERS_CHANGED) {
                if (id.equals(selected)) stopTyping();
                typing.clear(id);
                refreshTyping();
            }
            listLoader.reset();
            summaries.remove(id);
            renderConversations();
            refreshConversations(null);
            if (id.equals(selected) && selectedGroup) refreshGroupDetails();
            if (searchedText != null) { searchLoader.reset(); loadSearch(null); }
        }
        if (event.eventType() == SocketEventType.E2EE_KEYS_REQUESTED
                || event.eventType() == SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE) {
            if (selectedGroup && selected != null && selected.toString().equals(event.payload().path("conversationId").asText())) refreshGroupDetails();
            if (searchedText != null) { searchLoader.reset(); loadSearch(null); }
        }
        if (event.eventType() == SocketEventType.MESSAGE_REACTED || event.eventType() == SocketEventType.RECEIPT_UPDATED) {
            UUID conversation = UUID.fromString(event.payload().get("conversationId").asString());
            UUID self = service.session().sessionInfo().orElseThrow().user().id();
            if (event.eventType() == SocketEventType.RECEIPT_UPDATED
                    && self.toString().equals(event.payload().path("userId").asText())) {
                if ("READ".equals(event.payload().path("state").asText())) {
                    setUnread(conversation, 0);
                    // Another device may have read only part of the conversation.
                    refreshConversations(null);
                }
            } else if (conversation.equals(selected)) {
                if (historyBusy) updatesDuringLoad.add(event);
                applyMessageUpdate(event);
            }
            return;
        }
        if (event.eventType() == SocketEventType.MESSAGE_CREATED) {
            UUID conversation = UUID.fromString(event.payload().get("conversationId").asString());
            UUID self = service.session().sessionInfo().orElseThrow().user().id();
            var sender = event.payload().path("senderUserId");
            if (sender.isString() && typing.messageCreated(conversation, UUID.fromString(sender.asString()))) refreshTyping();
            boolean incoming = !self.toString().equals(sender.asText());
            boolean keepPosition = viewingSearchResults || highlightedMessage != null || newerHistoryCursor != null
                    || newMessagesPending || isHistoryScrolledUp();
            if (incoming && (!conversation.equals(selected) || keepPosition)) {
                var summary = summaries.get(conversation);
                if (summary != null) setUnread(conversation, summary.unreadCount() + 1);
            }
            // Reload visible data from DB: delayed push events must never reintroduce self-deleted content.
            // Keep the displayed search/history window until the user chooses Latest.
            if (conversation.equals(selected)) {
                if (keepPosition && incoming) {
                    newMessagesPending = true;
                    updateLatestVisibility();
                } else if (!keepPosition) {
                    // Reload before reading: delayed events must not restore deleted or undecipherable content.
                    requestHistory(HistoryLoad.LATEST, () -> service.history(conversation, null));
                }
            }
            refreshConversations(null);
        }
        if (event.eventType() == SocketEventType.SYSTEM_CONNECTED) {
            lastReadRequest = null;
            feedback.setText(""); refreshConversations(null);
            if (selected != null) loadLatest();
        }
        if ((event.eventType() == SocketEventType.PRESENCE_CHANGED
                || event.eventType() == SocketEventType.PRESENCE_SNAPSHOT
                || event.eventType() == SocketEventType.BLOCK_UPDATED)
                && !refreshingList) refreshConversations(null);
    }

    private void cacheGroup(GroupDetailDto group) {
        var old = summaries.get(group.id());
        summaries.put(group.id(), new ConversationSummaryDto(group.id(), ConversationType.GROUP, group.name(),
                null, null, true, old == null ? 0 : old.unreadCount(), group.members().size(), old == null ? null : old.lastMessagePreview(),
                old == null ? null : old.lastMessageAt(), group.createdAt(), null));
    }

    private void onGroup(ViewLoadState<GroupDetailDto> state) {
        if (!active || !selectedGroup) return;
        if (state.failure() != null) {
            groupStatus.setText(state.failure().message());
            if (state.failure().isPermissionDenied() || state.failure().httpStatus() == 404) {
                UUID removed = selected;
                resetTyping();
                typing.clear(removed);
                refreshTyping();
                service.forgetGroup(selected);
                if (searchedText != null) {
                    searchHits.values().removeIf(hit -> hit.conversationId().equals(removed));
                    renderGlobalSearch();
                }
                messages.clear(); rows.getChildren().clear(); selectedMessageIds.clear(); retryRequests.clear(); draft.clear();
                summaries.remove(selected);
                selected = null;
                selectedGroup = false;
                title.setText("Bạn không còn truy cập được nhóm này");
                navigator.closeDrawer();
                navigator.closePopover();
                renderConversations();
                updateActions();
            }
            if (state.failure().isSessionExpired()) showFailure(state.failure().cause());
            return;
        }
        if (state.data() == null || state.refreshing()) return;
        cacheGroup(state.data());
        groupMemberNames.clear();
        state.data().members().forEach(member -> groupMemberNames.put(member.userId(), member.fullName()));
        title.setText(state.data().name());
        groupStatus.setText(service.groupReady(selected) ? state.data().members().size() + " thành viên · Mã hóa đầu cuối"
                : "Đang chờ thành viên có khóa online để cấp khóa. Chưa thể gửi tin.");
        if (viewingSearchResults || newMessagesPending) {
            renderMessages(false); revealHighlighted();
        } else loadLatestHistory();
        renderConversations();
        updateActions();
    }

    private void showFailure(Throwable error) {
        var failure = LoadFailure.fromThrowable(error);
        showError(failure.message());
        if (failure.isSessionExpired()) {
            navigator.closePopover();
            UserApplication.closeChatSession(); navigator.reset(UserViews.SIGN_IN);
        } else if (failure.isPermissionDenied()) {
            navigator.closePopover();
            resetTyping();
            typing.clear(selected);
            refreshTyping();
            permissionDenied = true;
            newMessagesPending = false;
            messages.clear(); rows.getChildren().clear(); selectedMessageIds.clear();
            updateActions();
        }
    }

    public void showError(String message) { feedback.setText(message); }
    private enum HistoryLoad { LATEST, OLDER, NEWER, ANCHOR }
}
