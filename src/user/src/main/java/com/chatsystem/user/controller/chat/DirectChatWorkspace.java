package com.chatsystem.user.controller.chat;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.socket.*;
import com.chatsystem.desktop.async.*;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.*;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.control.ConversationAvatar;
import com.chatsystem.user.control.ConversationCell;
import com.chatsystem.user.control.ChatMessageRow;
import com.chatsystem.user.control.SearchResultCard;
import org.kordamp.ikonli.javafx.FontIcon;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The live DTO-backed portion of U-SCR-07. Existing mock controllers remain available for UI previews. */
public final class DirectChatWorkspace {
    private final BorderPane workspace;
    private final VBox emptyWorkspace;
    private final VBox historyArea;
    private final Label status;
    private final ConversationAvatar avatar;
    private final Button infoButton;
    private final ToggleButton groupFilter;
    private Dialog<ButtonType> peerDialog;
    private final UserChatService service;
    private final ViewNavigator navigator;
    private final TextField conversationFilter;
    private final VBox sidebar;
    private final BorderPane chat;
    private final ListView<ConversationSummaryDto> conversations;
    private final Map<UUID, ConversationSummaryDto> summaries = new HashMap<>();
    private final Map<UUID, MessageDto> messages = new HashMap<>();
    private final Map<UUID, SendMessageRequest> retryRequests = new HashMap<>();
    private final VBox rows;
    private final ScrollPane scroll;
    private final TextArea draft;
    private final Label title;
    private final Label feedback = new Label();
    private final Button send;
    private final Button older = new Button("Tải tin cũ");
    private final Button moreConversations = new Button("Thêm hội thoại");
    private final OlderMessagesHeader olderStatus = new OlderMessagesHeader();
    private final StateContentPane listPane;
    private final StateContentPane historyPane;
    private final AsyncViewLoader<String, CursorPage<ConversationSummaryDto>> listLoader;
    private final AsyncViewLoader<String, MessageWindowResponse> historyLoader;
    private final UiTaskScope tasks = new UiTaskScope();
    private final Consumer<SocketEvent<JsonNode>> listener = event -> Platform.runLater(() -> onEvent(event));
    private final JsonMapper mapper = JsonMapper.builder().build();
    private UUID selected;
    private UUID selectAfterRefresh;
    private String nextConversationCursor;
    private String nextHistoryCursor;
    private boolean active;
    private boolean loadingOlder;
    private boolean olderLoading;
    private boolean refreshingList;
    private boolean updatingConversations;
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
        groupFilter = node(workspace, "groupFilter", ToggleButton.class);
        scroll = node(chat, "historyScroll", ScrollPane.class);
        rows = (VBox) scroll.getContent();
        draft = node(chat, "draftField", TextArea.class);
        title = node(chat, "conversationTitle", Label.class);
        status = node(chat, "conversationStatus", Label.class);
        avatar = node(chat, "conversationAvatar", ConversationAvatar.class);
        send = node(chat, "sendMessage", Button.class);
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
        sidebar.getChildren().add(listIndex, listPane);

        this.service=Objects.requireNonNull(service);
        this.navigator=navigator;
        listLoader=new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null),page -> false,
                this::onConversations);
        historyLoader=new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null),page -> false,
                this::onHistory);
        buildSidebar();
        buildChat();
    }

    private static <T extends Node> T node(javafx.scene.Parent root, String id, Class<T> type) {
        return type.cast(Objects.requireNonNull(root.lookup("#" + id), "Missing FXML node: " + id));
    }

    private static Button iconButton(String id, String icon, String tooltip) {
        var button = new Button(null, new FontIcon(icon));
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
        var field = new TextField(); field.setId("directPeerUsername");
        field.setPromptText("Tên đăng nhập");
        var errorLabel = new Label();
        errorLabel.setId("directPeerError");
        errorLabel.setWrapText(true);
        errorLabel.getStyleClass().add("chat-selection-warning");
        errorLabel.visibleProperty().bind(errorLabel.textProperty().isNotEmpty());
        errorLabel.managedProperty().bind(errorLabel.visibleProperty());
        field.textProperty().addListener((obs, old, value) -> errorLabel.setText(""));
        var body = new VBox(12, new Label("Bắt đầu trò chuyện"), field, errorLabel);
        body.setPadding(new Insets(24));
        var pane = peerDialog.getDialogPane();
        navigator.themes().apply(pane);
        pane.getStylesheets().addAll(UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css").toExternalForm(),
                UserApplication.class.getResource("/com/chatsystem/user/css/chat.css").toExternalForm());
        pane.getStyleClass().add("chat-group-dialog");
        pane.setContent(body);
        var open = new ButtonType("Mở chat", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(ButtonType.CANCEL, open);
        var submit = (Button) pane.lookupButton(open); submit.setId("openDirectChat");
        submit.getStyleClass().add("chat-primary");
        submit.disableProperty().bind(field.textProperty().isEmpty());
        submit.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            errorLabel.setText("");
            openPeer(null, field.getText().strip(), errorLabel::setText);
        });
        field.setOnAction(event -> submit.fire());
        peerDialog.show(); field.requestFocus();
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
        status.setGraphic(new FontIcon(encrypted ? "fth-lock" : "fth-circle"));
    }


    public void enter() {
        active=true; showConversation();
        service.addListener(listener);
        refreshConversations(null);
        tasks.track(service.connect()).whenComplete((value,error) -> Platform.runLater(() -> {
            if (active && error!=null) showError("Chưa kết nối được chat realtime. Đang thử kết nối lại.");
        }));
    }

    public void leave() {
        active=false;
        service.removeListener(listener);
        if (peerDialog != null) peerDialog.close();
        if (infoButton.getContextMenu() != null) infoButton.getContextMenu().hide();
        tasks.cancelAll();
        listLoader.reset();historyLoader.reset();
        listPane.apply(ViewLoadState.empty());historyPane.apply(ViewLoadState.empty());
        messages.clear();retryRequests.clear();summaries.clear();draft.clear();
    }

    private void buildSidebar() {
        conversations.setCellFactory(list -> ConversationCell.live());
        conversations.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
            if (!updatingConversations && row != null && !row.id().equals(selected)) select(row);
        });
        conversationFilter.setPromptText("Tìm tên hội thoại");
        conversationFilter.textProperty().addListener((obs, old, value) -> renderConversations(conversationFilter.getText()));
        var unread = node(workspace, "unreadFilter", ToggleButton.class);
        unread.setDisable(true); unread.setTooltip(new Tooltip("Trạng thái chưa đọc chưa được hỗ trợ"));
        var all = node(workspace, "allFilter", ToggleButton.class); all.setSelected(true);
        all.setOnAction(event -> renderConversations(conversationFilter.getText()));
        groupFilter.setOnAction(event -> renderConversations(conversationFilter.getText()));
        groupFilter.setVisible(false);
        groupFilter.managedProperty().bind(groupFilter.visibleProperty());
        var header = (HBox) node(workspace, "createGroup", Button.class).getParent();
        var create = node(workspace, "createGroup", Button.class);
        create.setVisible(false);
        var direct = iconButton("newDirectChat", "fth-edit", "Cuộc trò chuyện mới");
        direct.setOnAction(event -> showPeerDialog()); header.getChildren().add(direct);
        var refresh = iconButton("refreshConversations", "fth-refresh-cw", "Làm mới hội thoại");
        refresh.setOnAction(event -> { refreshConversations(null); if (selected != null) loadHistory(false); });
        moreConversations.setId("moreConversations"); moreConversations.getStyleClass().add("chat-outline");
        moreConversations.setOnAction(event -> refreshConversations(nextConversationCursor));
        moreConversations.managedProperty().bind(moreConversations.visibleProperty());
        moreConversations.visibleProperty().bind(moreConversations.disabledProperty().not());
        moreConversations.setDisable(true);
        var footer = new HBox(8, refresh, moreConversations); footer.setAlignment(Pos.CENTER_LEFT); footer.setPadding(new Insets(8,16,8,16));
        sidebar.getChildren().add(footer);
        var global = node(workspace, "globalSearch", ScrollPane.class); global.setVisible(false);
        for (var button : emptyWorkspace.lookupAll(".button")) if (button instanceof Button b) {
            b.setText("Bắt đầu trò chuyện"); b.setOnAction(event -> showPeerDialog());
        }
        if (!false) for (var note : emptyWorkspace.lookupAll(".chat-empty-note")) { note.setVisible(false); note.setManaged(false); }

    }

    private void buildChat() {
        feedback.setId("chatFeedback"); feedback.setWrapText(true); feedback.getStyleClass().add("chat-caption");
        feedback.managedProperty().bind(feedback.visibleProperty());
        feedback.visibleProperty().bind(feedback.textProperty().isNotEmpty());
        older.setId("loadOlderMessages"); older.getStyleClass().add("chat-outline"); older.setDisable(true);
        older.setOnAction(event -> loadHistory(true));
        var paging = new FlowPane(8, 8, older );
        var notice = node(chat, "historyNotice", VBox.class);
        notice.getChildren().setAll(feedback, paging, olderStatus);
        historyPane.setEmptyState("Chưa có tin nhắn", "Gửi lời chào để bắt đầu cuộc trò chuyện.");
        historyPane.setOnRetry(() -> loadHistory(false));
        historyPane.apply(ViewLoadState.empty());
        draft.setDisable(true);
        draft.textProperty().addListener((obs, old, value) -> send.setDisable(selected == null || value.isBlank()));
        draft.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !event.isShiftDown()) { event.consume(); sendDraft(); }
        });
        send.setOnAction(event -> sendDraft());
        var ai = node(chat, "aiAssistantButton", Button.class); ai.setVisible(false); ai.setManaged(false);
        infoButton.setDisable(true);
        older.managedProperty().bind(older.visibleProperty()); older.visibleProperty().bind(older.disabledProperty().not());
        showConversation();
    }

    public void openPeer(UUID peerId,String username) {
        openPeer(peerId, username, this::showError);
    }

    private void openPeer(UUID peerId, String username, Consumer<String> onError) {
        if (peerId==null && (username==null || username.isBlank())) { onError.accept("Nhập username người nhận.");return; }
        tasks.track(service.openDirect(peerId,username)).whenComplete((id,error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error!=null) {
                var failure = LoadFailure.fromThrowable(error);
                // Opening another peer does not revoke access to the selected conversation.
                if (failure.isSessionExpired()) showFailure(error);
                else onError.accept(failure.message());
                return;
            }
            if (peerDialog != null) peerDialog.close();
            selectAfterRefresh=id;
            refreshConversations(null);
        }));
    }

    private void refreshConversations(String cursor) {
        if (!active) return;
        refreshingList=true;
        listLoader.load(Objects.toString(cursor,"first"),() -> service.conversations(cursor));
    }

    private void onConversations(ViewLoadState<CursorPage<ConversationSummaryDto>> state) {
        if (!active) return;
        listPane.apply(state);
        if (state.failure()!=null) { refreshingList=false;showFailure(state.failure().cause()); }
        if (state.data()==null || state.refreshing()) return;
        refreshingList=false;
        state.data().items().forEach(row -> summaries.put(row.id(),row));
        nextConversationCursor=state.data().nextCursor();
        moreConversations.setDisable(!state.data().hasMore());
        renderConversations("");
        if (summaries.isEmpty()) listPane.apply(ViewLoadState.empty());
        if (selectAfterRefresh!=null && summaries.containsKey(selectAfterRefresh)) {
            var row=summaries.get(selectAfterRefresh);selectAfterRefresh=null;
            conversations.getSelectionModel().select(row);
        }
    }

    private void renderConversations(String filter) {
        UUID current=selected;
        var items=summaries.values().stream().filter(row -> !groupFilter.isSelected() || row.encrypted()).filter(row -> row.title().toLowerCase(Locale.ROOT)
                .contains(filter.toLowerCase(Locale.ROOT))).sorted(Comparator
                .comparing((ConversationSummaryDto row) -> row.lastMessageAt()==null ? row.createdAt() : row.lastMessageAt())
                .reversed().thenComparing(ConversationSummaryDto::id)).toList();
        updatingConversations = true;
        conversations.getItems().setAll(items);
        items.stream().filter(row -> row.id().equals(current)).findFirst()
                .ifPresent(row -> conversations.getSelectionModel().select(row));
        updatingConversations = false;
    }

    private void select(ConversationSummaryDto conversation) {
        selected=conversation.id();
        messages.clear();rows.getChildren().clear();draft.clear();feedback.setText("");
        nextHistoryCursor=null;older.setDisable(true);olderStatus.showIdle();
        title.setText(conversation.title());draft.setDisable(false);
        loadHistory(false);
        showConversation();
    }

    private void loadHistory(boolean previousPage) {
        if (!active || selected==null || (previousPage && (olderLoading || nextHistoryCursor==null))) return;
        loadingOlder=previousPage;olderLoading=previousPage;
        if (previousPage) {
            oldHeight=rows.getBoundsInLocal().getHeight();oldScroll=scroll.getVvalue();
            olderStatus.showLoading();older.setDisable(true);
        }
        UUID id=selected;
        String cursor=previousPage ? nextHistoryCursor : null;
        historyLoader.load(id+":"+Objects.toString(cursor,"first"),() -> service.history(id,cursor));
    }

    private void onHistory(ViewLoadState<MessageWindowResponse> state) {
        if (!active) return;
        if (!loadingOlder) historyPane.apply(state);
        if (state.failure()!=null) {
            olderLoading=false;
            if (loadingOlder) olderStatus.showError(state.failure().message(),() -> loadHistory(true));
            showFailure(state.failure().cause());return;
        }
        if (state.data()==null || state.refreshing()) return;
        boolean prepend=loadingOlder;
        olderLoading=false;olderStatus.showIdle();
        state.data().items().forEach(message -> messages.put(message.id(),message));
        nextHistoryCursor=state.data().nextCursor();
        older.setDisable(nextHistoryCursor==null);
        renderMessages(!prepend);
        historyPane.apply(messages.isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(messages));
        if (prepend) Platform.runLater(() -> {
            if (active) OlderMessagesHeader.preserveScrollOnPrepend(scroll,oldHeight,oldScroll);
        });
    }

    private void sendDraft() {
        if (selected==null || draft.getText().isBlank()) return;
        String text=draft.getText();
        var request=new SendMessageRequest(UUID.randomUUID(),selected,text,null,null);
        draft.clear();
        sendRequest(request);
    }

    private void sendRequest(SendMessageRequest request) {
        retryRequests.put(request.messageId(),request);
        UUID sender=service.session().sessionInfo().orElseThrow().user().id();
        messages.put(request.messageId(),new MessageDto(request.messageId(),request.conversationId(),sender,
                Instant.now(),request.contentPlain(),null,null,null,MessageDeliveryState.PENDING));
        historyPane.apply(ViewLoadState.content(messages));renderMessages(true);
        tasks.track(service.send(request)).whenComplete((message,error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error==null) retryRequests.remove(request.messageId());
            if (!request.conversationId().equals(selected)) return;
            if (error==null) { messages.put(message.id(),message);refreshConversations(null); }
            else {
                var previous=messages.get(request.messageId());
                if (previous!=null && previous.state()!=MessageDeliveryState.STORED)
                    messages.put(previous.id(),new MessageDto(previous.id(),previous.conversationId(),previous.senderUserId(),
                            previous.createdAt(),previous.contentPlain(),null,null,null,MessageDeliveryState.FAILED));
                showFailure(error);
            }
            renderMessages(true);
        }));
    }

    private void renderMessages(boolean bottom) {
        UUID user=service.session().sessionInfo().orElseThrow().user().id();
        rows.getChildren().clear();
        messages.values().stream().sorted(Comparator.comparing(MessageDto::createdAt).thenComparing(MessageDto::id))
                .forEach(message -> rows.getChildren().add(messageRow(message, user)));
        if (bottom) Platform.runLater(() -> { if (active) scroll.setVvalue(1); });
    }

    private Node messageRow(MessageDto message, UUID user) {
        String sender = user.equals(message.senderUserId()) ? "Bạn" : title.getText();
        var display = new ChatMessageRow.Message(message.id().toString(), Objects.toString(message.contentPlain(), "Tin đã thu hồi"), message.createdAt(), message.state());
        var row = new ChatMessageRow(display, sender, user.equals(message.senderUserId()), null, false, false, null);
        row.setId("message-" + message.id());

        var retry = retryRequests.get(message.id());
        if (message.state() == MessageDeliveryState.FAILED && retry != null) {
            var button = new Button("Gửi lại"); button.getStyleClass().add("chat-outline");
            button.setOnAction(event -> sendRequest(retry)); row.getChildren().add(button);
        }
        return row;
    }

    private void onEvent(SocketEvent<JsonNode> event) {
        if (!active) return;
        if (event.eventType()==SocketEventType.SESSION_REVOKED || event.eventType()==SocketEventType.SYSTEM_CLOSE) {
            if (service.session().isAuthenticated() && event.eventType()!=SocketEventType.SESSION_REVOKED) return;
            UserApplication.closeChatSession();navigator.reset(UserViews.SIGN_IN);return;
        }
        if (event.eventType()==SocketEventType.MESSAGE_CREATED) {
            var message=mapper.treeToValue(event.payload(),MessageDto.class);
            if (message.conversationId().equals(selected)) {
                boolean atBottom=scroll.getVvalue()>.95;
                messages.put(message.id(),message);retryRequests.remove(message.id());
                historyPane.apply(ViewLoadState.content(messages));renderMessages(atBottom);
            }
            refreshConversations(null);
        }
        if (event.eventType()==SocketEventType.SYSTEM_CONNECTED) {
            feedback.setText("");refreshConversations(null);
            if (selected!=null) loadHistory(false);
        }
        if ((event.eventType()==SocketEventType.PRESENCE_CHANGED || event.eventType()==SocketEventType.PRESENCE_SNAPSHOT)
                && !refreshingList) refreshConversations(null);
    }

    private void showFailure(Throwable error) {
        var failure=LoadFailure.fromThrowable(error);
        showError(failure.message());
        if (failure.isSessionExpired()) {
            UserApplication.closeChatSession();navigator.reset(UserViews.SIGN_IN);
        } else if (failure.isPermissionDenied()) {
            messages.clear();rows.getChildren().clear();draft.setDisable(true);send.setDisable(true);
        }
    }
    public void showError(String message) { feedback.setText(message); }
}
