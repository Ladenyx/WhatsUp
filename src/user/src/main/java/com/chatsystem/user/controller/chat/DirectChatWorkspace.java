package com.chatsystem.user.controller.chat;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.user.controller.group.GroupFormController;
import com.chatsystem.user.navigation.UserViewInputs;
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

/** Live direct-chat view. Mock controllers are used only by the Version 1 preview. */
public final class DirectChatWorkspace {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final UserChatService service;
    private final ViewNavigator navigator;
    private final VBox sidebar = new VBox(10);
    private final BorderPane chat = new BorderPane();
    private final ListView<ConversationSummaryDto> conversations = new ListView<>();
    private final Map<UUID, ConversationSummaryDto> summaries = new HashMap<>();
    private final Map<UUID, MessageDto> messages = new HashMap<>();
    private final Map<UUID, SendMessageRequest> retryRequests = new HashMap<>();
    private final Set<UUID> selectedMessageIds = new HashSet<>();
    private final VBox rows = new VBox(12);
    private final ScrollPane scroll = new ScrollPane(rows);
    private final TextArea draft = new TextArea();
    private final TextField conversationFilter = new TextField();
    private final Label title = new Label("Chọn một đoạn chat");
    private final Label feedback = new Label();
    private final Button send = new Button("Gửi");
    private final Button older = new Button("Tải tin cũ");
    private final Button newer = new Button("Tải tin mới hơn");
    private final Button latest = new Button("Tin mới nhất");
    private final Button deleteSelected = new Button("Xóa phía mình");
    private final Button clearHistory = new Button("Xóa lịch sử phía mình");
    private final Button groupInfo = new Button("Thông tin nhóm");
    private final Label groupStatus = new Label();
    private final AsyncViewLoader<UUID, GroupDetailDto> groupLoader;
    private boolean selectedGroup;
    private final Map<UUID, String> groupMemberNames = new HashMap<>();
    private final Button moreConversations = new Button("Thêm hội thoại");
    private final OlderMessagesHeader olderStatus = new OlderMessagesHeader();
    private final StateContentPane listPane = new StateContentPane(conversations, new ConversationListSkeleton());
    private final StateContentPane historyPane = new StateContentPane(scroll, new MessageHistorySkeleton());
    private final TextField searchText = new TextField();
    private final ComboBox<String> searchScope = new ComboBox<>();
    private final ListView<MessageSearchHitDto> searchResults = new ListView<>();
    private final Button moreResults = new Button("Thêm kết quả");
    private final StateContentPane searchPane = new StateContentPane(searchResults, new SearchResultsSkeleton(2));
    private final Map<UUID, MessageSearchHitDto> searchHits = new LinkedHashMap<>();
    private final AsyncViewLoader<String, CursorPage<ConversationSummaryDto>> listLoader;
    private final AsyncViewLoader<String, MessageWindowResponse> historyLoader;
    private final AsyncViewLoader<String, CursorPage<MessageSearchHitDto>> searchLoader;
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
    private UUID searchedConversation;
    private boolean active;
    private boolean historyBusy;
    private boolean mutating;
    private boolean viewingAnchor;
    private boolean refreshingList;
    private boolean updatingConversations;
    private HistoryLoad historyLoad = HistoryLoad.LATEST;
    private double oldHeight;
    private double oldScroll;

    public DirectChatWorkspace(UserChatService service, ViewNavigator navigator) {
        this.service = Objects.requireNonNull(service);
        this.navigator = navigator;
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

    public Node sidebar() { return sidebar; }
    public Node chat() { return chat; }

    public void enter() {
        active = true;
        service.addListener(listener);
        refreshConversations(null);
        tasks.track(service.connect()).whenComplete((value, error) -> Platform.runLater(() -> {
            if (active && error != null) showError("Chưa kết nối được chat realtime. Đang thử kết nối lại.");
        }));
    }

    public void leave() {
        active = false;
        service.removeListener(listener);
        tasks.close();
        listLoader.close();
        historyLoader.close();
        searchLoader.close();
        groupLoader.close();
        listPane.close();
        historyPane.close();
        searchPane.close();
        messages.clear();
        retryRequests.clear();
        summaries.clear();
        selectedMessageIds.clear();
        searchHits.clear();
        draft.clear();
    }

    private void buildSidebar() {
        sidebar.setId("conversationSidebar");
        sidebar.getStyleClass().add("chat-sidebar");
        sidebar.setPadding(new Insets(12));
        sidebar.setPrefWidth(350);
        TextField peer = new TextField();
        peer.setId("directPeerUsername");
        peer.setPromptText("Username người nhận");
        Button open = new Button("Mở chat");
        open.setId("openDirectChat");
        open.setOnAction(event -> openPeer(null, peer.getText().strip()));
        peer.setOnAction(event -> openPeer(null, peer.getText().strip()));
        conversationFilter.setPromptText("Lọc tên hội thoại");
        conversationFilter.textProperty().addListener((obs, old, value) -> renderConversations());
        conversations.setId("conversationItems");
        conversations.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(ConversationSummaryDto row, boolean empty) {
                super.updateItem(row, empty);
                setText(empty || row == null ? null : row.title() + " · "
                        + (row.type() == ConversationType.GROUP ? row.memberCount() + " thành viên"
                                : row.peerPresence() == PresenceStatus.ONLINE ? "Online" : "Offline")
                        + "\n" + Objects.toString(row.lastMessagePreview(), row.type() == ConversationType.GROUP
                                ? (row.lastMessageAt() == null ? "Nhóm mã hóa · chưa có tin" : "Tin nhắn mã hóa") : "Chưa có tin nhắn"));
            }
        });
        conversations.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
            if (!updatingConversations && row != null && !row.id().equals(selected)) select(row.id());
        });
        Button refresh = new Button("Làm mới");
        refresh.setOnAction(event -> {
            refreshConversations(null);
            if (selected != null) loadLatest();
        });
        moreConversations.setOnAction(event -> refreshConversations(nextConversationCursor));
        moreConversations.setDisable(true);
        listPane.setEmptyState("Chưa có hội thoại", "Nhập username để bắt đầu chat.");
        listPane.setOnRetry(() -> refreshConversations(null));
        VBox.setVgrow(listPane, Priority.ALWAYS);
        Button createGroup = new Button("Nhóm mới");
        createGroup.setId("createGroup");
        createGroup.setOnAction(event -> navigator.showModal(UserViews.CREATE_GROUP,
                new GroupFormController.Input(GroupFormController.Mode.CREATE, "", group -> {
                    if (!active) return;
                    cacheGroup(group);
                    select(group.id());
                    renderConversations();
                    refreshConversations(null);
                })));
        sidebar.getChildren().addAll(new HBox(12, new Label("Đoạn chat"), createGroup), new HBox(8, peer, open), conversationFilter,
                listPane, new HBox(8, refresh, moreConversations), buildSearch());
    }

    private Node buildSearch() {
        searchText.setId("messageSearchQuery");
        searchText.setPromptText("Tìm nội dung tin nhắn (Enter)");
        searchScope.setId("messageSearchScope");
        searchScope.getItems().addAll("Hội thoại này", "Tất cả chat riêng");
        searchScope.getSelectionModel().selectFirst();
        searchText.textProperty().addListener((obs, old, value) -> resetSearch());
        searchScope.valueProperty().addListener((obs, old, value) -> resetSearch());
        Button find = new Button("Tìm");
        find.setId("searchMessages");
        find.setOnAction(event -> startSearch());
        searchText.setOnAction(event -> startSearch());
        searchResults.setId("messageSearchResults");
        searchResults.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(MessageSearchHitDto hit, boolean empty) {
                super.updateItem(hit, empty);
                if (empty || hit == null) { setText(null); return; }
                var conversation = summaries.get(hit.conversationId());
                setText((conversation == null ? "Hội thoại " + hit.conversationId() : conversation.title())
                        + " · " + TIME.format(hit.createdAt()) + "\n" + hit.snippet());
                setWrapText(true);
            }
        });
        searchResults.setOnMouseClicked(event -> openSearchSelection());
        searchResults.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) openSearchSelection();
        });
        moreResults.setId("moreSearchResults");
        moreResults.setDisable(true);
        moreResults.setOnAction(event -> loadSearch(nextSearchCursor));
        searchPane.setEmptyState("Không có kết quả", "Nhập từ khóa và nhấn Enter để tìm.");
        searchPane.setOnRetry(() -> loadSearch(null));
        searchPane.apply(ViewLoadState.empty());
        searchPane.setPrefHeight(180);
        return new VBox(6, searchText, new HBox(8, searchScope, find), searchPane, moreResults);
    }

    private void buildChat() {
        title.setId("conversationTitle");
        title.getStyleClass().add("chat-header-title");
        feedback.setId("chatFeedback");
        feedback.setWrapText(true);
        older.setId("loadOlderMessages");
        newer.setId("loadNewerMessages");
        latest.setId("loadLatestMessages");
        deleteSelected.setId("deleteSelectedMessages");
        clearHistory.setId("clearHistoryForSelf");
        older.setOnAction(event -> loadPage(HistoryLoad.OLDER));
        newer.setOnAction(event -> loadPage(HistoryLoad.NEWER));
        latest.setOnAction(event -> loadLatest());
        deleteSelected.setOnAction(event -> confirmDelete(List.copyOf(selectedMessageIds)));
        clearHistory.setOnAction(event -> confirmClear());
        updateActions();
        groupInfo.setId("groupInfo");
        groupInfo.setOnAction(event -> {
            if (selectedGroup && selected != null) navigator.showDrawer(UserViews.CONVERSATION_INFO,
                    new UserViewInputs.Conversation(selected.toString()));
        });
        groupStatus.setId("groupChatStatus");
        groupStatus.setWrapText(true);
        FlowPane actions = new FlowPane(8, 8, groupInfo, older, newer, latest, deleteSelected, clearHistory);
        VBox top = new VBox(8, title, groupStatus, feedback, actions, olderStatus);
        top.setPadding(new Insets(16));
        chat.setTop(top);
        scroll.setId("historyScroll");
        scroll.setFitToWidth(true);
        rows.setId("messageRows");
        rows.setPadding(new Insets(16));
        historyPane.setEmptyState("Chưa có tin nhắn", "Bắt đầu cuộc trò chuyện bằng tin nhắn đầu tiên.");
        historyPane.setOnRetry(() -> loadLatest());
        chat.setCenter(historyPane);
        historyPane.apply(ViewLoadState.empty());
        draft.setId("draftField");
        draft.setPromptText("Nhập tin nhắn");
        draft.setWrapText(true);
        draft.setPrefRowCount(2);
        send.setId("sendMessage");
        send.setDisable(true);
        send.getStyleClass().add("chat-primary-btn");
        draft.textProperty().addListener((obs, old, value) -> updateActions());
        draft.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !event.isShiftDown()) { event.consume(); sendDraft(); }
        });
        send.setOnAction(event -> sendDraft());
        HBox composer = new HBox(8, draft, send);
        composer.setPadding(new Insets(16));
        HBox.setHgrow(draft, Priority.ALWAYS);
        chat.setBottom(composer);
        draft.setDisable(true);
    }

    public void openPeer(UUID peerId, String username) {
        if (peerId == null && (username == null || username.isBlank())) { showError("Nhập username người nhận."); return; }
        tasks.track(service.openDirect(peerId, username)).whenComplete((id, error) -> Platform.runLater(() -> {
            if (!active) return;
            if (error != null) { showFailure(error); return; }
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
            conversations.getSelectionModel().select(row);
        }
    }

    private void renderConversations() {
        String filter = conversationFilter.getText().toLowerCase(Locale.ROOT);
        var items = summaries.values().stream().filter(row -> row.title().toLowerCase(Locale.ROOT).contains(filter))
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
    }

    private void select(UUID conversation) {
        selected = conversation;
        var summary = summaries.get(conversation);
        selectedGroup = summary != null && summary.type() == ConversationType.GROUP;
        groupMemberNames.clear();
        groupLoader.reset();
        historyLoader.reset();
        navigator.closeDrawer();
        title.setText(summary == null ? "Hội thoại " + conversation : summary.title());
        messages.clear();
        selectedMessageIds.clear();
        draft.clear();
        feedback.setText("");
        groupStatus.setText("");
        groupStatus.setVisible(selectedGroup);
        groupStatus.setManaged(selectedGroup);
        updateActions();
        chat.setCenter(historyPane);
        if (searchScope.getSelectionModel().getSelectedIndex() == 0) resetSearch();
        loadLatest();
    }

    private void loadLatest() {
        if (!active || selected == null) return;
        if (selectedGroup) {
            groupStatus.setText("Đang tải thông tin nhóm...");
            UUID id = selected;
            groupLoader.load(id, () -> service.groupDetail(id).thenCompose(group ->
                    service.prepareGroup(id).thenApply(ready -> group)));
            updateActions();
            return;
        }
        loadLatestHistory();
    }

    private void loadLatestHistory() {
        viewingAnchor = false;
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
        if (historyLoad != HistoryLoad.OLDER && historyLoad != HistoryLoad.NEWER) historyPane.apply(state);
        if (state.failure() != null) {
            historyBusy = false;
            if (historyLoad == HistoryLoad.OLDER) olderStatus.showError(state.failure().message(), () -> loadPage(HistoryLoad.OLDER));
            if (historyLoad == HistoryLoad.ANCHOR && state.failure().httpStatus() == 404) {
                searchHits.remove(highlightedMessage);
                searchResults.getItems().setAll(searchHits.values());
                highlightedMessage = null;
            }
            updateActions();
            showFailure(state.failure().cause());
            return;
        }
        if (state.data() == null || state.refreshing()) return;
        historyBusy = false;
        olderStatus.showIdle();
        state.data().items().forEach(this::storeMessage);
        if (historyLoad != HistoryLoad.NEWER) nextHistoryCursor = state.data().nextCursor();
        if (historyLoad != HistoryLoad.OLDER) newerHistoryCursor = state.data().newerCursor();
        updateActions();
        renderMessages(historyLoad == HistoryLoad.LATEST);
        if (historyLoad == HistoryLoad.OLDER) {
            Platform.runLater(() -> {
                if (active) OlderMessagesHeader.preserveScrollOnPrepend(scroll, oldHeight, oldScroll);
            });
        } else if (historyLoad == HistoryLoad.ANCHOR) {
            revealHighlighted();
        }
    }

    private void startSearch() {
        resetSearch();
        if (selectedGroup && searchScope.getSelectionModel().getSelectedIndex() == 0) {
            showError("Tìm nội dung nhóm chưa sẵn sàng trong phiên bản này."); return;
        }
        if (searchText.getText().isBlank()) { showError("Nhập từ khóa cần tìm."); return; }
        if (searchScope.getSelectionModel().getSelectedIndex() == 0 && selected == null) {
            showError("Chọn hội thoại hoặc đổi sang Tất cả chat riêng."); return;
        }
        searchedText = searchText.getText().strip();
        searchedConversation = searchScope.getSelectionModel().getSelectedIndex() == 0 ? selected : null;
        loadSearch(null);
    }

    private void resetSearch() {
        searchLoader.reset();
        searchedText = null;
        nextSearchCursor = null;
        searchHits.clear();
        searchResults.getItems().clear();
        moreResults.setDisable(true);
        searchPane.apply(ViewLoadState.empty());
    }

    private void loadSearch(String cursor) {
        if (!active || searchedText == null) return;
        String query = searchedText;
        UUID scope = searchedConversation;
        searchLoader.load(scope + ":" + query + ":" + cursor, () -> service.search(scope, query, cursor));
    }

    private void onSearch(ViewLoadState<CursorPage<MessageSearchHitDto>> state) {
        if (!active) return;
        searchPane.apply(state);
        if (state.failure() != null) showFailure(state.failure().cause());
        if (state.data() == null || state.refreshing()) return;
        state.data().items().forEach(hit -> searchHits.put(hit.messageId(), hit));
        searchResults.getItems().setAll(searchHits.values());
        nextSearchCursor = state.data().nextCursor();
        moreResults.setDisable(!state.data().hasMore());
        if (searchHits.isEmpty()) searchPane.apply(ViewLoadState.empty());
    }

    private void openSearchSelection() {
        var hit = searchResults.getSelectionModel().getSelectedItem();
        if (hit == null || !active) return;
        if (!hit.conversationId().equals(selected)) select(hit.conversationId());
        viewingAnchor = true;
        highlightedMessage = hit.messageId();
        messages.clear();
        selectedMessageIds.clear();
        requestHistory(HistoryLoad.ANCHOR, () -> service.aroundMessage(hit.conversationId(), hit.messageId()));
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
        if (!confirm("Xóa " + ids.size() + " tin phía mình?", "Người khác vẫn giữ những tin này.")) return;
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
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.CANCEL, ButtonType.OK);
        alert.setTitle("Xóa phía mình");
        alert.setHeaderText(header);
        if (chat.getScene() != null) alert.initOwner(chat.getScene().getWindow());
        return alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private void applySelfChange(JsonNode payload, boolean clear) {
        UUID conversation = UUID.fromString(payload.get("conversationId").asString());
        if (conversation.equals(selected)) {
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
            searchResults.getItems().clear();
            nextSearchCursor = null;
            moreResults.setDisable(true);
            loadSearch(null);
        }
    }

    private void storeMessage(MessageDto message) {
        messages.put(message.id(), message);
    }

    private void sendDraft() {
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
                loadLatest();
                refreshConversations(null);
            } else {
                var previous = messages.get(request.messageId());
                if (previous != null && previous.state() != MessageDeliveryState.STORED) {
                    storeMessage(new MessageDto(previous.id(), previous.conversationId(), previous.senderUserId(),
                            previous.createdAt(), previous.contentPlain(), null, null, null, MessageDeliveryState.FAILED));
                }
                showFailure(error);
            }
            renderMessages(!viewingAnchor);
        }));
    }

    private void renderMessages(boolean bottom) {
        UUID user = service.session().sessionInfo().orElseThrow().user().id();
        rows.getChildren().clear();
        messages.values().stream().sorted(Comparator.comparing(MessageDto::createdAt).thenComparing(message -> message.id().toString()))
                .forEach(message -> rows.getChildren().add(messageRow(message, user)));
        historyPane.apply(messages.isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(messages));
        if (bottom) Platform.runLater(() -> { if (active) scroll.setVvalue(1); });
    }

    private Node messageRow(MessageDto message, UUID user) {
        Label text = new Label(Objects.toString(service.messageText(message), "Tin đã thu hồi"));
        text.setWrapText(true);
        text.setMaxWidth(520);
        text.getStyleClass().addAll("chat-bubble", user.equals(message.senderUserId())
                ? "chat-bubble-outgoing" : "chat-bubble-incoming");
        String state = switch (message.state()) {
            case PENDING -> "Đang gửi";
            case FAILED -> "Gửi lỗi";
            default -> "Đã lưu";
        };
        String author = selectedGroup ? (user.equals(message.senderUserId()) ? "Bạn" : groupMemberNames.getOrDefault(
                message.senderUserId(), "Thành viên " + message.senderUserId().toString().substring(0, 8))) + " · " : "";
        Label meta = new Label(author + TIME.format(message.createdAt()) + " · " + state);
        meta.getStyleClass().add("chat-caption");
        VBox bubble = new VBox(4, text, meta);
        bubble.setId("message-" + message.id());
        bubble.setPadding(new Insets(10));
        if (message.id().equals(highlightedMessage)) bubble.getStyleClass().add("chat-search-highlight");
        HBox row = new HBox(8);
        row.setAlignment(user.equals(message.senderUserId()) ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
        if (message.state().isAcceptedByServer()) {
            CheckBox check = new CheckBox();
            check.setId("select-message-" + message.id());
            check.setAccessibleText("Chọn tin để xóa phía mình");
            check.setSelected(selectedMessageIds.contains(message.id()));
            check.selectedProperty().addListener((obs, old, value) -> {
                if (value && selectedMessageIds.size() >= 50) {
                    check.setSelected(false); showError("Chỉ chọn tối đa 50 tin mỗi lần."); return;
                }
                if (value) selectedMessageIds.add(message.id()); else selectedMessageIds.remove(message.id());
                updateActions();
            });
            row.getChildren().add(check);
            MenuItem remove = new MenuItem("Xóa phía mình");
            remove.setOnAction(event -> confirmDelete(List.of(message.id())));
            text.setContextMenu(new ContextMenu(remove));
        }
        var retry = retryRequests.get(message.id());
        if (message.state() == MessageDeliveryState.FAILED && retry != null) {
            Button button = new Button("Gửi lại");
            button.setOnAction(event -> sendRequest(retry));
            bubble.getChildren().add(button);
        }
        row.getChildren().add(bubble);
        return row;
    }

    private void updateActions() {
        older.setDisable(selected == null || historyBusy || nextHistoryCursor == null);
        newer.setDisable(selected == null || historyBusy || newerHistoryCursor == null);
        latest.setDisable(selected == null || historyBusy);
        clearHistory.setDisable(selected == null || mutating);
        groupInfo.setDisable(selected == null || !selectedGroup);
        draft.setDisable(selected == null || (selectedGroup && !service.groupReady(selected)));
        send.setDisable(draft.isDisabled() || draft.getText().isBlank());
        deleteSelected.setText("Xóa phía mình (" + selectedMessageIds.size() + ")");
        deleteSelected.setDisable(mutating || selectedMessageIds.isEmpty());
    }

    private void onEvent(SocketEvent<JsonNode> event) {
        if (!active) return;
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
            listLoader.reset();
            summaries.remove(id);
            renderConversations();
            refreshConversations(null);
            if (id.equals(selected) && selectedGroup) loadLatest();
        }
        if (event.eventType() == SocketEventType.E2EE_KEYS_REQUESTED
                || event.eventType() == SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE) {
            if (selectedGroup && selected != null && selected.toString().equals(event.payload().path("conversationId").asText())) loadLatest();
        }
        if (event.eventType() == SocketEventType.MESSAGE_CREATED) {
            UUID conversation = UUID.fromString(event.payload().get("conversationId").asString());
            // Reload visible data from DB: delayed push events must never reintroduce self-deleted content.
            if (conversation.equals(selected) && !viewingAnchor) {
                requestHistory(HistoryLoad.LATEST, () -> service.history(conversation, null));
            }
            refreshConversations(null);
        }
        if (event.eventType() == SocketEventType.SYSTEM_CONNECTED) {
            feedback.setText(""); refreshConversations(null);
            if (selected != null) loadLatest();
        }
        if ((event.eventType() == SocketEventType.PRESENCE_CHANGED || event.eventType() == SocketEventType.PRESENCE_SNAPSHOT)
                && !refreshingList) refreshConversations(null);
    }

    private void cacheGroup(GroupDetailDto group) {
        var old = summaries.get(group.id());
        summaries.put(group.id(), new ConversationSummaryDto(group.id(), ConversationType.GROUP, group.name(),
                null, null, true, 0, group.members().size(), old == null ? null : old.lastMessagePreview(),
                old == null ? null : old.lastMessageAt(), group.createdAt(), null));
    }

    private void onGroup(ViewLoadState<GroupDetailDto> state) {
        if (!active || !selectedGroup) return;
        if (state.failure() != null) {
            groupStatus.setText(state.failure().message());
            if (state.failure().isPermissionDenied() || state.failure().httpStatus() == 404) {
                service.forgetGroup(selected);
                messages.clear(); rows.getChildren().clear(); selectedMessageIds.clear(); retryRequests.clear(); draft.clear();
                summaries.remove(selected);
                selected = null;
                selectedGroup = false;
                title.setText("Bạn không còn truy cập được nhóm này");
                navigator.closeDrawer();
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
        title.setText(state.data().name() + " · " + state.data().members().size() + " thành viên");
        groupStatus.setText(service.groupReady(selected) ? "Tin nhóm được mã hóa đầu cuối · AES-GCM"
                : "Đang chờ thành viên có khóa online để cấp khóa. Chưa thể gửi tin.");
        loadLatestHistory();
        renderConversations();
        updateActions();
    }

    private void showFailure(Throwable error) {
        var failure = LoadFailure.fromThrowable(error);
        showError(failure.message());
        if (failure.isSessionExpired()) {
            UserApplication.closeChatSession(); navigator.reset(UserViews.SIGN_IN);
        } else if (failure.isPermissionDenied()) {
            messages.clear(); rows.getChildren().clear(); selectedMessageIds.clear();
            draft.setDisable(true); send.setDisable(true); updateActions();
        }
    }

    public void showError(String message) { feedback.setText(message); }
    private enum HistoryLoad { LATEST, OLDER, NEWER, ANCHOR }
}
