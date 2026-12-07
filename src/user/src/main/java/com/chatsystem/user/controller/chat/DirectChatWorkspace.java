package com.chatsystem.user.controller.chat;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.socket.*;
import com.chatsystem.desktop.async.*;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.*;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final UserChatService service;
    private final ViewNavigator navigator;
    private final VBox sidebar = new VBox(12);
    private final BorderPane chat = new BorderPane();
    private final ListView<ConversationSummaryDto> conversations = new ListView<>();
    private final Map<UUID, ConversationSummaryDto> summaries = new HashMap<>();
    private final Map<UUID, MessageDto> messages = new HashMap<>();
    private final Map<UUID, SendMessageRequest> retryRequests = new HashMap<>();
    private final VBox rows = new VBox(12);
    private final ScrollPane scroll = new ScrollPane(rows);
    private final TextArea draft = new TextArea();
    private final Label title = new Label("Chọn một đoạn chat");
    private final Label feedback = new Label();
    private final Button send = new Button("Gửi");
    private final Button older = new Button("Tải tin cũ");
    private final Button moreConversations = new Button("Thêm hội thoại");
    private final OlderMessagesHeader olderStatus = new OlderMessagesHeader();
    private final StateContentPane listPane = new StateContentPane(conversations,new ConversationListSkeleton());
    private final StateContentPane historyPane = new StateContentPane(scroll,new MessageHistorySkeleton());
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
    private double oldHeight;
    private double oldScroll;

    public DirectChatWorkspace(UserChatService service, ViewNavigator navigator) {
        this.service=Objects.requireNonNull(service);
        this.navigator=navigator;
        listLoader=new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null),page -> false,
                this::onConversations);
        historyLoader=new AsyncViewLoader<>(() -> service.session().sessionToken().orElse(null),page -> false,
                this::onHistory);
        buildSidebar();
        buildChat();
    }

    public Node sidebar() { return sidebar; }
    public Node chat() { return chat; }

    public void enter() {
        active=true;
        service.addListener(listener);
        refreshConversations(null);
        tasks.track(service.connect()).whenComplete((value,error) -> Platform.runLater(() -> {
            if (active && error!=null) showError("Chưa kết nối được chat realtime. Đang thử kết nối lại.");
        }));
    }

    public void leave() {
        active=false;
        service.removeListener(listener);
        tasks.close();
        listLoader.close();historyLoader.close();
        listPane.close();historyPane.close();
        messages.clear();retryRequests.clear();summaries.clear();draft.clear();
    }

    private void buildSidebar() {
        sidebar.setId("conversationSidebar");
        sidebar.getStyleClass().add("chat-sidebar");
        sidebar.setPadding(new Insets(16));sidebar.setPrefWidth(320);
        TextField peer = new TextField();
        peer.setId("directPeerUsername");peer.setPromptText("Username người nhận");
        Button open = new Button("Mở chat");open.setId("openDirectChat");
        Runnable openAction=() -> openPeer(null,peer.getText().strip());
        open.setOnAction(event -> openAction.run());peer.setOnAction(event -> openAction.run());
        TextField filter = new TextField();filter.setPromptText("Lọc tên hội thoại");
        filter.textProperty().addListener((obs,old,value) -> renderConversations(value));
        conversations.setId("conversationItems");
        conversations.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(ConversationSummaryDto row,boolean empty) {
                super.updateItem(row,empty);
                if (empty || row==null) { setText(null);return; }
                setText(row.title()+" · "+(row.peerPresence()==com.chatsystem.common.domain.PresenceStatus.ONLINE
                        ? "Online" : "Offline")+"\n"+Objects.toString(row.lastMessagePreview(),"Chưa có tin nhắn"));
            }
        });
        conversations.getSelectionModel().selectedItemProperty().addListener((obs,old,row) -> {
            if (row!=null && !row.id().equals(selected)) select(row);
        });
        Button refresh = new Button("Làm mới");refresh.setOnAction(event -> refreshConversations(null));
        moreConversations.setOnAction(event -> refreshConversations(nextConversationCursor));
        moreConversations.setDisable(true);
        listPane.setEmptyState("Chưa có hội thoại","Nhập username để bắt đầu chat.");
        listPane.setOnRetry(() -> refreshConversations(null));
        VBox.setVgrow(listPane,Priority.ALWAYS);
        sidebar.getChildren().addAll(new Label("Đoạn chat"),new HBox(8,peer,open),filter,listPane,
                new HBox(8,refresh,moreConversations));
    }

    private void buildChat() {
        title.setId("conversationTitle");title.getStyleClass().add("chat-header-title");
        feedback.setId("chatFeedback");feedback.setWrapText(true);
        older.setId("loadOlderMessages");older.setDisable(true);
        older.setOnAction(event -> loadHistory(true));
        VBox top=new VBox(8,title,feedback,older,olderStatus);top.setPadding(new Insets(16));
        chat.setTop(top);
        scroll.setId("historyScroll");scroll.setFitToWidth(true);rows.setId("messageRows");
        rows.setPadding(new Insets(16));
        historyPane.setEmptyState("Chưa có tin nhắn","Bắt đầu cuộc trò chuyện bằng tin nhắn đầu tiên.");
        historyPane.setOnRetry(() -> loadHistory(false));
        chat.setCenter(historyPane);
        historyPane.apply(ViewLoadState.empty());
        draft.setId("draftField");draft.setPromptText("Nhập tin nhắn");draft.setWrapText(true);draft.setPrefRowCount(2);
        send.setId("sendMessage");send.setDisable(true);send.getStyleClass().add("chat-primary-btn");
        draft.textProperty().addListener((obs,old,value) -> send.setDisable(selected==null || value.isBlank()));
        draft.setOnKeyPressed(event -> {
            if (event.getCode()==KeyCode.ENTER && !event.isShiftDown()) { event.consume();sendDraft(); }
        });
        send.setOnAction(event -> sendDraft());
        HBox composer=new HBox(8,draft,send);composer.setPadding(new Insets(16));HBox.setHgrow(draft,Priority.ALWAYS);
        chat.setBottom(composer);draft.setDisable(true);
    }

    public void openPeer(UUID peerId,String username) {
        if (peerId==null && (username==null || username.isBlank())) { showError("Nhập username người nhận.");return; }
        tasks.track(service.openDirect(peerId,username)).whenComplete((id,error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error!=null) { showFailure(error);return; }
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
        var items=summaries.values().stream().filter(row -> row.title().toLowerCase(Locale.ROOT)
                .contains(filter.toLowerCase(Locale.ROOT))).sorted(Comparator
                .comparing((ConversationSummaryDto row) -> row.lastMessageAt()==null ? row.createdAt() : row.lastMessageAt())
                .reversed().thenComparing(ConversationSummaryDto::id)).toList();
        conversations.getItems().setAll(items);
        items.stream().filter(row -> row.id().equals(current)).findFirst()
                .ifPresent(row -> conversations.getSelectionModel().select(row));
    }

    private void select(ConversationSummaryDto conversation) {
        selected=conversation.id();
        messages.clear();rows.getChildren().clear();draft.clear();feedback.setText("");
        nextHistoryCursor=null;older.setDisable(true);olderStatus.showIdle();
        title.setText(conversation.title());draft.setDisable(false);
        loadHistory(false);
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
                .forEach(message -> {
                    Label text=new Label(Objects.toString(message.contentPlain(),"Tin đã thu hồi"));text.setWrapText(true);
                    text.setMaxWidth(520);text.getStyleClass().addAll("chat-bubble", user.equals(message.senderUserId()) ? "chat-bubble-outgoing" : "chat-bubble-incoming");
                    String state=switch (message.state()) {
                        case PENDING -> "Đang gửi";
                        case FAILED -> "Gửi lỗi";
                        default -> "Đã lưu";
                    };
                    Label meta=new Label(TIME.format(message.createdAt())+" · "+state);
                    meta.getStyleClass().add("chat-caption");
                    VBox bubble=new VBox(4,text,meta);bubble.setId("message-"+message.id());
                    bubble.setPadding(new Insets(10));
                    var retry=retryRequests.get(message.id());
                    if (message.state()==MessageDeliveryState.FAILED && retry!=null) {
                        Button button=new Button("Gửi lại");button.setOnAction(event -> sendRequest(retry));
                        bubble.getChildren().add(button);
                    }
                    HBox row=new HBox(bubble);row.setAlignment(user.equals(message.senderUserId()) ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
                    rows.getChildren().add(row);
                });
        if (bottom) Platform.runLater(() -> { if (active) scroll.setVvalue(1); });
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
