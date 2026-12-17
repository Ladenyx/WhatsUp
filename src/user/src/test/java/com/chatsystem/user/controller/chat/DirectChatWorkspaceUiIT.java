package com.chatsystem.user.controller.chat;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.dto.ai.*;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.socket.*;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.user.service.UserAuthService;
import com.chatsystem.user.e2ee.LocalKeyStore;
import com.sun.net.httpserver.HttpServer;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Run separately from other JavaFX test classes because the toolkit cannot be restarted. */
@EnabledIfSystemProperty(named = "chatsystem.uiTests", matches = "true")
class DirectChatWorkspaceUiIT {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID MESSAGE = UUID.randomUUID();
    private static final UUID OTHER_CONVERSATION = UUID.randomUUID();
    private static final UUID OTHER_MESSAGE = UUID.randomUUID();
    private static final UUID GROUP = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID CANDIDATE = UUID.randomUUID();
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private HttpServer server;
    private ServerSocket socketServer;
    private Socket socket;
    private volatile DataOutputStream socketOutput;
    private final CountDownLatch socketReady = new CountDownLatch(1);
    private volatile boolean anchorHasMoreNewer;
    private volatile List<MessageDto> latestMessages;
    private volatile List<MessageDto> anchorMessages;
    private long eventSequence;
    private UserChatService service;
    private ViewNavigator navigator;
    private DirectChatWorkspace controller;
    private BorderPane root;
    private Stage stage;
    private volatile ErrorCode responseError;
    private volatile AiAssistRequest aiRequest;
    private volatile ErrorCode aiError;
    private volatile CountDownLatch aiGate;
    private final CountDownLatch aiResponded = new CountDownLatch(1);
    private volatile List<MessageDto> olderMessages;
    private volatile boolean includeOtherConversation;
    private volatile GroupDetailDto group;
    private volatile Context groupKeys;
    private final AtomicInteger groupDetailRequests = new AtomicInteger();
    private final AtomicInteger historyRequests = new AtomicInteger();
    @TempDir Path keys;

    @BeforeAll
    static void startJavaFx() throws Exception {
        var ready = new CountDownLatch(1);
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            ready.countDown();
        });
        assertTrue(ready.await(10, TimeUnit.SECONDS));
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @BeforeEach
    void openExistingConversation() throws Exception {
        socketServer = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            try {
                socket = socketServer.accept();
                SocketFrameCodec.readFrame(new DataInputStream(socket.getInputStream()));
                socketOutput = new DataOutputStream(socket.getOutputStream());
                SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.ephemeral(
                        SocketEventType.SYSTEM_CONNECTED, UUID.randomUUID(), null, Instant.now(),
                        new SocketConnectedPayload(UUID.randomUUID(), USER, SessionScope.USER_CLIENT, 0, Instant.now(), 60))));
            } catch (java.io.IOException error) {
                throw new java.io.UncheckedIOException(error);
            }
        });
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        var now = Instant.now();
        var summary = new ConversationSummaryDto(CONVERSATION, ConversationType.DIRECT, "Existing peer",
                UUID.randomUUID(), PresenceStatus.OFFLINE, false, 0, 2, "Existing message", now, now, null);
        var message = new MessageDto(MESSAGE, CONVERSATION, USER, now, "Existing message",
                null, null, null, MessageDeliveryState.STORED);
        latestMessages = List.of(message);
        anchorMessages = latestMessages;
        server.createContext("/api/v1/conversations", exchange -> {
            Object response;
            int status = 200;
            if (exchange.getRequestURI().getPath().endsWith("/direct")) {
                exchange.getRequestBody().readAllBytes();
                var error = responseError;
                response = error == null ? new DirectConversationResponse(CONVERSATION)
                        : ApiError.of(error, "Open failed: " + error, now, "/api/v1/conversations/direct", "test");
                if (error != null) status = error.defaultStatus();
            } else if (exchange.getRequestURI().getPath().endsWith("/messages/search")) {
                response = new CursorPage<>(List.of(new MessageSearchHitDto(
                        MESSAGE, CONVERSATION, USER, now, "Existing message")), null, false);
            } else if (exchange.getRequestURI().getPath().endsWith("/messages")) {
                historyRequests.incrementAndGet();
                String query = exchange.getRequestURI().getQuery();
                if (exchange.getRequestURI().getPath().contains(OTHER_CONVERSATION.toString())) {
                    response = new MessageWindowResponse(List.of(new MessageDto(OTHER_MESSAGE, OTHER_CONVERSATION,
                            USER, now, "Other conversation message", null, null, null, MessageDeliveryState.STORED)),
                            null, false, null, false, null);
                } else if (group != null && exchange.getRequestURI().getPath().contains(CONVERSATION.toString())) {
                    // Refreshing the sidebar also reloads the direct chat before switching to the group.
                    response = new MessageWindowResponse(List.of(message), null, false, null, false, null);
                } else if (query.contains("aroundMessageId=")) {
                    response = new MessageWindowResponse(anchorMessages, "older-page", true,
                            anchorHasMoreNewer ? "newer-page" : null, anchorHasMoreNewer, MESSAGE);
                } else if (query.contains("cursor=")) {
                    response = new MessageWindowResponse(olderMessages == null ? List.of(message) : olderMessages, null, false, "newer-page", true, null);
                } else {
                    response = new MessageWindowResponse(latestMessages, "older-page", true, null, false, null);
                }
            } else {
                var groupSummary = new ConversationSummaryDto(GROUP, ConversationType.GROUP, "Test group",
                        null, null, true, 0, 2, null, now, now, null);
                var other = new ConversationSummaryDto(OTHER_CONVERSATION, ConversationType.DIRECT, "Other peer",
                        UUID.randomUUID(), PresenceStatus.OFFLINE, false, 2, 2, "Other conversation message",
                        now.minusSeconds(60), now.minusSeconds(60), null);
                response = new CursorPage<>(group != null ? List.of(summary, groupSummary)
                        : includeOtherConversation ? List.of(summary, other) : List.of(summary), null, false);
            }
            byte[] bytes = MAPPER.writeValueAsBytes(response);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/v1/messages/search", exchange -> {
            byte[] bytes = MAPPER.writeValueAsBytes(new CursorPage<>(List.of(new MessageSearchHitDto(
                    MESSAGE, CONVERSATION, USER, now, "Existing message")), null, false));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/v1/e2ee/devices", exchange -> {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/v1/groups", exchange -> {
            Object response;
            if (exchange.getRequestURI().getPath().endsWith("/e2ee")) response = groupKeys;
            else if (exchange.getRequestURI().getPath().endsWith("/candidates")) {
                response = List.of(new GroupDetailDto.Candidate(CANDIDATE, "candidate", "New member"));
            } else {
                groupDetailRequests.incrementAndGet();
                response = group;
            }
            byte[] bytes = MAPPER.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/v1/ai/assist", exchange -> {
            aiRequest = MAPPER.readValue(exchange.getRequestBody(), AiAssistRequest.class);
            try {
                if (aiGate != null) aiGate.await(5, TimeUnit.SECONDS);
                Object response = aiError == null ? new AiAssistResponse(aiRequest.mode(), List.of("AI one", "AI two", "AI three"))
                        : ApiError.of(aiError, "AI unavailable", Instant.now(), "/api/v1/ai/assist", "test");
                byte[] bytes = MAPPER.writeValueAsBytes(response);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(aiError == null ? 200 : aiError.defaultStatus(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); aiResponded.countDown(); }
        });
        server.start();
        var config = new ClientConfig(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "127.0.0.1", socketServer.getLocalPort(),
                Duration.ofSeconds(1), Duration.ofSeconds(3), null, null);
        System.setProperty("chatsystem.keys.dir", keys.toString());
        var auth = new UserAuthService(config);
        service = UserApplication.newChatSession(auth);
        service.addListener(event -> {
            if (event.eventType() == SocketEventType.SYSTEM_CONNECTED) Platform.runLater(socketReady::countDown);
        });
        service.session().updateSession("test-token", new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT,
                now, new AuthenticatedUserSummary(USER, "self", "Self", "self@example.test",
                UserRole.USER, AccountStatus.ACTIVE, true)));
        fx(() -> {
            System.setProperty("chatsystem.mock", "false");
            UserApplication.configureClient();
            navigator = UserApplication.createNavigator(new UserAuthService(config));
            root = FXMLLoader.load(UserApplication.class.getResource(
                    "/com/chatsystem/user/fxml/messaging/conversations.fxml"));
            root.getStyleClass().add("user-shell");
            navigator.themes().apply(root);
            root.getStylesheets().addAll(
                    UserApplication.class.getResource("/com/chatsystem/user/css/chat-tokens.css").toExternalForm(),
                    UserApplication.class.getResource("/com/chatsystem/user/css/chat.css").toExternalForm());
            controller = new DirectChatWorkspace(service, navigator, root);
            stage = new Stage();
            ((javafx.scene.layout.StackPane) navigator.getRoot().lookup("#viewHost")).getChildren().setAll(root);
            stage.setScene(new Scene(navigator.getRoot(), 1200, 720));
            stage.show();
            controller.enter();
            return null;
        });
        assertTrue(socketReady.await(5, TimeUnit.SECONDS));
        // Drain the connection callback before selecting a conversation.
        fx(() -> null);
        awaitFx(() -> !conversations().getItems().isEmpty());
        fx(() -> { conversations().getSelectionModel().selectFirst(); return null; });
        awaitFx(() -> root.lookup("#message-" + MESSAGE) != null);
        fx(() -> { draft().setText("Unsent draft"); return null; });
    }

    @AfterEach
    void closeWindow() throws Exception {
        try {
            fx(() -> {
                if (controller != null) controller.leave();
                if (navigator != null) navigator.close();
                if (stage != null) stage.close();
                return null;
            });
        } finally {
            UserApplication.closeChatSession();
            System.clearProperty("chatsystem.keys.dir");
            if (server != null) server.stop(0);
            if (socket != null) socket.close();
            if (socketServer != null) socketServer.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"NOT_FOUND, missing", "VALIDATION_ERROR, self", "BLOCKED_BY_RELATIONSHIP, blocked",
            "ACCOUNT_LOCKED, locked"})
    void rejectedPeerShowsErrorInsideDialogAndPreservesCurrentChat(ErrorCode error, String username) throws Exception {
        responseError = error;
        var pane = openDialog(username);
        fx(() -> { ((Button) pane.lookup("#openDirectChat")).fire(); return null; });
        awaitFx(() -> pane.lookup("#directPeerError") instanceof Label label && !label.getText().isBlank());
        fx(() -> {
            var label = (Label) pane.lookup("#directPeerError");
            assertEquals("Open failed: " + error, label.getText());
            assertTrue(label.isVisible());
            assertTrue(label.isManaged());
            assertTrue(pane.getScene().getWindow().isShowing());
            pane.applyCss();
            pane.layout();
            var bounds = label.localToScene(label.getBoundsInLocal());
            assertTrue(bounds.getHeight() > 0);
            assertTrue(bounds.getMaxY() <= pane.getScene().getHeight(), "Error must fit inside the dialog");
            assertNotEquals(label.getText(), ((Label) root.lookup("#chatFeedback")).getText());
            assertCurrentChatUnchanged();
            return null;
        });
    }

    @Test
    void failedOpenOutsideDialogAlsoPreservesCurrentChat() throws Exception {
        responseError = ErrorCode.BLOCKED_BY_RELATIONSHIP;
        fx(() -> { controller.openPeer(UUID.randomUUID(), null); return null; });
        awaitFx(() -> ((Label) root.lookup("#chatFeedback")).getText().startsWith("Open failed:"));
        fx(() -> { assertCurrentChatUnchanged(); return null; });
    }

    @Test
    void correctedUsernameCanRetryAndSuccessClosesDialog() throws Exception {
        responseError = ErrorCode.NOT_FOUND;
        var pane = openDialog("missing");
        fx(() -> { ((Button) pane.lookup("#openDirectChat")).fire(); return null; });
        awaitFx(() -> pane.lookup("#directPeerError") instanceof Label label && !label.getText().isBlank());
        responseError = null;
        var dialogWindow = fx(() -> pane.getScene().getWindow());
        fx(() -> {
            ((TextField) pane.lookup("#directPeerUsername")).setText("valid-peer");
            assertEquals("", ((Label) pane.lookup("#directPeerError")).getText());
            ((Button) pane.lookup("#openDirectChat")).fire();
            return null;
        });
        awaitFx(() -> !dialogWindow.isShowing());
    }

    @Test
    void whitespaceUsernameShowsValidationInsideDialog() throws Exception {
        var pane = openDialog("   ");
        fx(() -> {
            ((Button) pane.lookup("#openDirectChat")).fire();
            var label = (Label) pane.lookup("#directPeerError");
            assertEquals("Nhập username người nhận.", label.getText());
            assertTrue(label.isVisible());
            assertCurrentChatUnchanged();
            return null;
        });
    }

    @Test
    void expiredSessionStillReturnsToSignIn() throws Exception {
        responseError = ErrorCode.UNAUTHORIZED;
        var pane = openDialog("peer");
        fx(() -> { navigator.navigate(UserViews.CONTACTS); return null; });
        fx(() -> { ((Button) pane.lookup("#openDirectChat")).fire(); return null; });
        awaitFx(() -> navigator.currentViewProperty().get().equals(UserViews.SIGN_IN));
    }

    @Test
    void directInfoOpensVersionOneDrawerAndSearchAction() throws Exception {
        fx(() -> {
            var info = (Button) root.lookup("#conversationInfo");
            info.getTooltip().show(stage);
            info.fire();
            return null;
        });
        awaitFx(() -> navigator.getRoot().lookup("#clearConversationHistory") != null);
        fx(() -> {
            assertEquals("Thông tin đoạn chat", ((Label) navigator.getRoot().lookup("#drawerHeading")).getText());
            var clear = (Button) navigator.getRoot().lookup("#clearConversationHistory");
            assertTrue(clear.getStyleClass().contains("chat-drawer-action"));
            assertNotNull(clear.getGraphic());
            assertFalse(clear.isDisabled());
            var info = (Button) root.lookup("#conversationInfo");
            assertNull(info.getContextMenu(), "Info must reuse the V1 drawer");
            assertFalse(info.getTooltip().isShowing());
            ((Button) navigator.getRoot().lookup("#searchInConversation")).fire();
            assertNotNull(navigator.getRoot().lookup("#conversationSearchField"));
            assertEquals("Tìm trong đoạn chat", ((Label) navigator.getRoot().lookup("#drawerHeading")).getText());
            assertTrue(navigator.getRoot().lookup("#drawerBack").isVisible());
            assertCurrentChatUnchanged();
            ((Button) navigator.getRoot().lookup("#drawerClose")).fire();
            return null;
        });
        awaitFx(() -> navigator.getRoot().lookup("#drawer") == null || !navigator.getRoot().lookup("#drawer").isVisible());
        assertRealtimeMessageAppears();
        fx(() -> { assertFalse(root.lookup("#newMessagesAlert").isVisible()); return null; });
    }

    @Test
    void inConversationDrawerSearchFindsAndRevealsMessage() throws Exception {
        fx(() -> { ((Button) root.lookup("#conversationInfo")).fire(); return null; });
        awaitFx(() -> navigator.getRoot().lookup("#searchInConversation") != null);
        fx(() -> { ((Button) navigator.getRoot().lookup("#searchInConversation")).fire(); return null; });
        awaitFx(() -> navigator.getRoot().lookup("#conversationSearchField") != null);
        fx(() -> {
            var field = (TextField) navigator.getRoot().lookup("#conversationSearchField");
            field.setText("Existing");
            field.fireEvent(new javafx.event.ActionEvent());
            return null;
        });
        awaitFx(() -> navigator.getRoot().lookup("#drawer-hit-" + MESSAGE) != null);
        fx(() -> { ((Button) navigator.getRoot().lookup("#drawer-hit-" + MESSAGE)).fire(); return null; });
        awaitFx(() -> {
            var row = root.lookup("#message-" + MESSAGE);
            return row != null && row.getStyleClass().contains("chat-search-highlight")
                    && "Kết quả 1 / 1".equals(((Label) navigator.getRoot().lookup("#localResultCount")).getText());
        });
    }

    @Test
    void directDrawerCanEnterMessageSelection() throws Exception {
        fx(() -> { ((Button) root.lookup("#conversationInfo")).fire(); return null; });
        awaitFx(() -> navigator.getRoot().lookup("#selectMessages") != null);
        fx(() -> {
            ((Button) navigator.getRoot().lookup("#selectMessages")).fire();
            assertTrue(root.lookup("#selectionHeader").isVisible());
            assertFalse(root.lookup("#composer").isVisible());
            assertNotNull(root.lookup("#message-" + MESSAGE));
            return null;
        });
    }

    private void pushTyping(UUID conversation, UUID sender, String name, boolean typing) throws Exception {
        var now = Instant.now();
        var payload = new SocketTypingChangedPayload(conversation, sender, name, typing, now.plusSeconds(5));
        SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.ephemeral(
                SocketEventType.TYPING_CHANGED, UUID.randomUUID(), null, now, payload)));
    }

    @Test
    void sidebarTypingWorksWithoutSelectionAndClearsOnLeave() throws Exception {
        fx(() -> { controller.leave(); controller.enter(); return null; });
        awaitFx(() -> conversations().getSelectionModel().isEmpty() && !conversations().getItems().isEmpty());
        pushTyping(CONVERSATION, MEMBER, "Minh Anh", true);
        awaitFx(() -> conversations().lookupAll(".chat-sidebar-typing-pill").stream().anyMatch(Node::isVisible));
        fx(() -> {
            assertTrue(conversations().getSelectionModel().isEmpty());
            assertNull(root.lookup(".chat-typing-row"));
            controller.leave();
            return null;
        });
        awaitFx(() -> conversations().lookupAll(".chat-sidebar-typing-pill").stream().noneMatch(Node::isManaged));
    }

    private Node otherCell() {
        return conversations().lookupAll(".conversation-cell").stream()
                .filter(node -> node instanceof ListCell<?> item && item.getItem() instanceof ConversationSummaryDto chat
                        && chat.id().equals(OTHER_CONVERSATION)).findFirst().orElseThrow();
    }

    @Test
    void sidebarTypingReplacesPreviewThenRestoresItWithoutMovingMetadata() throws Exception {
        includeOtherConversation = true;
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> conversations().getItems().size() == 2);
        var original = fx(() -> {
            root.applyCss();
            root.layout();
            var preview = otherCell().lookup(".chat-caption");
            assertTrue(preview.isVisible());
            return preview.localToScene(preview.getLayoutBounds());
        });
        pushTyping(OTHER_CONVERSATION, MEMBER, "Minh Anh", true);
        awaitFx(() -> conversations().lookupAll(".chat-sidebar-typing-pill").stream().anyMatch(Node::isVisible));
        fx(() -> {
            var cell = otherCell();
            var pill = cell.lookup(".chat-sidebar-typing-pill");
            assertTrue(pill.isVisible() && pill.isManaged());
            assertEquals(3, pill.lookupAll(".chat-typing-dot").size());
            assertFalse(cell.lookup(".chat-caption").isVisible());
            var bounds = pill.localToScene(pill.getLayoutBounds());
            assertEquals(original.getMinX(), bounds.getMinX(), 1);
            assertEquals(original.getCenterY(), bounds.getCenterY(), 1);
            assertEquals("2", ((Label) cell.lookup(".chat-unread")).getText());
            for (var selector : List.of(".chat-time", ".chat-unread")) {
                var metadata = cell.lookup(selector);
                assertTrue(metadata.isVisible());
                assertTrue(pill.localToScene(pill.getLayoutBounds()).getMaxX()
                        < metadata.localToScene(metadata.getLayoutBounds()).getMinX());
            }
            assertNull(root.lookup(".chat-typing-row"));
            assertEquals(CONVERSATION, conversations().getSelectionModel().getSelectedItem().id());
            return null;
        });
        pushTyping(OTHER_CONVERSATION, MEMBER, "Minh Anh", false);
        awaitFx(() -> !otherCell().lookup(".chat-sidebar-typing-pill").isManaged());
        fx(() -> {
            var preview = (Label) otherCell().lookup(".chat-caption");
            assertTrue(preview.isVisible());
            assertEquals("Other conversation message", preview.getText());
            assertEquals(original, preview.localToScene(preview.getLayoutBounds()));
            return null;
        });
    }

    @Test
    void directTypingAddsOnlyOneRowAndClearsOnIncomingMessage() throws Exception {
        var original = fx(() -> root.lookup("#message-" + MESSAGE));
        pushTyping(CONVERSATION, MEMBER, "Minh Anh", true);
        awaitFx(() -> root.lookup(".chat-typing-row") != null);
        fx(() -> {
            var row = root.lookup(".chat-typing-row");
            assertSame(original, root.lookup("#message-" + MESSAGE));
            assertSame(row, ((VBox) root.lookup("#messageRows")).getChildren().getLast());
            assertEquals(1, row.lookupAll(".chat-message-avatar").size());
            assertEquals(3, row.lookupAll(".chat-typing-dot").size());
            assertFalse(row.lookup(".chat-message-author").isVisible());
            return null;
        });
        pushRealtimeMessage(CONVERSATION, MEMBER);
        awaitFx(() -> root.lookup(".chat-typing-row") == null);
    }

    @Test
    void typingTemporarilyReplacesEmptyHistoryUntilExpiry() throws Exception {
        latestMessages = List.of();
        fx(() -> { ((Button) root.lookup("#loadLatestMessages")).fire(); return null; });
        awaitFx(() -> root.lookup("#message-" + MESSAGE) == null);
        var now = Instant.now();
        var payload = new SocketTypingChangedPayload(CONVERSATION, MEMBER, "Minh Anh", true, now.plusSeconds(1));
        SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.ephemeral(
                SocketEventType.TYPING_CHANGED, UUID.randomUUID(), null, now, payload)));
        awaitFx(() -> {
            var row = root.lookup(".chat-typing-row");
            if (row == null) return false;
            for (var node = row; node != null; node = node.getParent()) {
                if (!node.isVisible()) return false;
            }
            return true;
        });
        awaitFx(() -> root.lookup(".chat-typing-row") == null);
    }

    @Test
    void groupTypingSharesOneBubbleAndUpdatesNamesInPlace() throws Exception {
        openGroup(true);
        pushTyping(GROUP, MEMBER, "Minh Anh", true);
        awaitFx(() -> root.lookup(".chat-typing-row .chat-message-author") instanceof Label label
                && label.getText().equals("Minh Anh"));
        var row = fx(() -> root.lookup(".chat-typing-row"));
        pushTyping(GROUP, CANDIDATE, "Tuấn Kiệt", true);
        pushTyping(GROUP, UUID.randomUUID(), "Bảo", true);
        awaitFx(() -> ((Label) row.lookup(".chat-message-author")).getText().equals("Minh Anh, Tuấn Kiệt +1"));
        fx(() -> {
            assertSame(row, root.lookup(".chat-typing-row"));
            assertEquals(3, row.lookupAll(".chat-message-avatar").size());
            assertEquals(1, row.lookupAll(".chat-typing-bubble").size());
            root.applyCss();
            root.layout();
            var avatars = (javafx.scene.layout.HBox) row.lookup(".chat-typing-avatars");
            assertTrue(avatars.getSpacing() < 0);
            assertTrue(avatars.getWidth() > 0);
            return null;
        });
        pushTyping(GROUP, MEMBER, "Minh Anh", false);
        awaitFx(() -> ((Label) row.lookup(".chat-message-author")).getText().equals("Tuấn Kiệt, Bảo"));
    }

    @Test
    void draftStartsTypingOnceAndStopsWhenCleared() throws Exception {
        socket.setSoTimeout(5000);
        var input = new DataInputStream(socket.getInputStream());
        // The fixture has already entered an unsent draft.
        fx(() -> { draft().appendText("!"); draft().clear(); return null; });
        for (boolean typing : List.of(true, false)) {
            var frame = MAPPER.readTree(SocketFrameCodec.readFrame(input));
            assertEquals("typing.update", frame.path("type").asString());
            assertEquals(new SocketTypingUpdatePayload(CONVERSATION, typing),
                    MAPPER.treeToValue(frame.path("payload"), SocketTypingUpdatePayload.class));
        }
    }

    @Test
    void oldGroupMessagesUseFormerMemberLabelAfterRemoval() throws Exception {
        openGroup(true);
        awaitFx(() -> "Known member".equals(((Label) root.lookup("#message-" + MESSAGE)
                .lookup(".chat-message-author")).getText()));
        group = new GroupDetailDto(GROUP, group.name(), USER, group.createdAt(), List.of(group.members().getFirst()));
        int requests = historyRequests.get();
        SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.sequenced(
                SocketEventType.GROUP_MEMBERS_CHANGED, UUID.randomUUID(), ++eventSequence, null, Instant.now(),
                MAPPER.valueToTree(java.util.Map.of("conversationId", GROUP)))));
        awaitFx(() -> historyRequests.get() > requests);
        awaitFx(() -> "Thành viên cũ".equals(((Label) root.lookup("#message-" + MESSAGE)
                .lookup(".chat-message-author")).getText()));
    }

    @Test
    void groupSendAcknowledgementReloadsHistoryWithoutReloadingGroupHeader() throws Exception {
        openGroup(true);
        int detailsBefore = groupDetailRequests.get();
        int historyBefore = historyRequests.get();
        socket.setSoTimeout(5000);
        var input = new DataInputStream(socket.getInputStream());
        var receipt = nextNonTypingFrame(input);
        assertEquals(SocketEventType.RECEIPT_READ.wireName(), receipt.path("type").asString());
        assertEquals(GROUP.toString(), receipt.path("payload").path("conversationId").asString());
        assertEquals(MESSAGE.toString(), receipt.path("payload").path("upToMessageId").asString());

        fx(() -> { draft().setText("New group message"); ((Button) root.lookup("#sendMessage")).fire(); return null; });
        var command = nextNonTypingFrame(input);
        assertEquals(SocketEventType.MESSAGE_SEND.wireName(), command.path("type").asString());
        var sent = MAPPER.treeToValue(command.path("payload"), SendMessageRequest.class);
        var stored = new MessageDto(sent.messageId(), GROUP, USER, Instant.now(), "New group message",
                null, null, null, MessageDeliveryState.STORED);
        latestMessages = List.of(latestMessages.getFirst(), stored);
        var statusChanges = new java.util.ArrayList<String>();
        fx(() -> {
            ((Label) root.lookup("#conversationStatus")).textProperty().addListener((obs, old, value) -> statusChanges.add(value));
            return null;
        });
        SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.sequenced(
                SocketEventType.MESSAGE_ACK, UUID.randomUUID(), ++eventSequence, UUID.fromString(command.path("requestId").asString()),
                Instant.now(), new SendMessageAckDto(sent.messageId(), GROUP, stored.createdAt(), MessageDeliveryState.STORED, 1))));
        awaitFx(() -> historyRequests.get() > historyBefore && root.lookup("#message-" + sent.messageId()) != null
                && ((Label) root.lookup("#message-" + sent.messageId()).lookup(".chat-bubble")).getText().equals("New group message"));
        fx(() -> {
            assertEquals(detailsBefore, groupDetailRequests.get(), "ACK should refresh messages without fetching group metadata or keys");
            assertFalse(statusChanges.contains("Đang tải thông tin nhóm..."));
            return null;
        });
    }

    @ParameterizedTest
    @CsvSource({"ADD", "REMOVE"})
    void memberChangesKeepSpecificWaitingForKeyErrorVisible(String action) throws Exception {
        openGroup(false);
        fx(() -> { ((Button) root.lookup("#conversationInfo")).fire(); return null; });
        awaitFx(() -> navigator.getRoot().lookup("#liveGroupName") != null);
        if (action.equals("ADD")) {
            fx(() -> { ((Button) navigator.getRoot().lookup("#addConversationMember")).fire(); return null; });
            awaitFx(() -> showingNode("#group-candidate-" + CANDIDATE) != null);
            fx(() -> {
                ((CheckBox) showingNode("#group-candidate-" + CANDIDATE)).fire();
                ((Button) showingNode("#groupFormSubmit")).fire();
                return null;
            });
            awaitFx(() -> showingNode("#groupFormError") instanceof Label label
                    && label.getText().equals("Đang chờ khóa nhóm; chưa thể thay đổi thành viên."));
            fx(() -> {
                assertTrue(showingNode("#footnote") instanceof Label label
                        && label.isVisible()
                        && label.getText().contains("AES-GCM"));
                return null;
            });
        } else {
            fx(() -> { ((Button) navigator.getRoot().lookup("#groupMemberActions-" + MEMBER)).fire(); return null; });
            awaitFx(() -> showingNode("#removeGroupMember-" + MEMBER) != null);
            fx(() -> { ((Button) showingNode("#removeGroupMember-" + MEMBER)).fire(); return null; });
            awaitFx(() -> showingNode("#removeGroupMemberSubmit") != null);
            fx(() -> { ((Button) showingNode("#removeGroupMemberSubmit")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#liveGroupFeedback") instanceof Label label
                    && label.getText().equals("Đang chờ khóa nhóm; chưa thể thay đổi thành viên."));
            // A successful metadata reload must not immediately erase the mutation error.
            service.groupDetail(GROUP).get(5, TimeUnit.SECONDS);
            fx(() -> {
                assertEquals("Đang chờ khóa nhóm; chưa thể thay đổi thành viên.",
                        ((Label) navigator.getRoot().lookup("#liveGroupFeedback")).getText());
                return null;
            });
        }
    }

    private void openGroup(boolean hasKey) throws Exception {
        var now = Instant.now();
        group = new GroupDetailDto(GROUP, "Test group", USER, now, List.of(
                new GroupDetailDto.Member(USER, "self", "Self", GroupMemberRole.ADMIN),
                new GroupDetailDto.Member(MEMBER, "member", "Known member", GroupMemberRole.MEMBER)));
        var identity = new LocalKeyStore(keys).load(USER);
        UUID epoch = UUID.randomUUID();
        groupKeys = new Context(GROUP, true, epoch, List.of(new Epoch(epoch, 1)), List.of(identity.device()),
                hasKey ? List.of(GroupCrypto.wrap(GROUP, epoch, identity, identity.device(), GroupCrypto.groupKey())) : List.of(), List.of());
        service.initializeSession().get(5, TimeUnit.SECONDS);
        latestMessages = List.of(new MessageDto(MESSAGE, GROUP, MEMBER, now, "Existing group message",
                null, null, null, MessageDeliveryState.STORED));
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> conversations().getItems().stream().anyMatch(row -> row.id().equals(GROUP)));
        fx(() -> { conversations().getSelectionModel().select(conversations().getItems().stream()
                .filter(row -> row.id().equals(GROUP)).findFirst().orElseThrow()); return null; });
        awaitFx(() -> root.lookup("#message-" + MESSAGE) != null
                && root.lookup("#message-" + MESSAGE).lookup(".chat-message-author") != null
                && ((Label) root.lookup("#conversationTitle")).getText().equals("Test group")
                && !((Label) root.lookup("#conversationStatus")).getText().equals("Đang tải thông tin nhóm..."));
    }

    private javafx.scene.Node showingNode(String selector) {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(window -> window.getScene().getRoot().lookup(selector)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
    }

    @ParameterizedTest
    @CsvSource(value = {"Unsent draft|REFINE", "''|RECOMMEND", "'   '|RECOMMEND"}, delimiter = '|')
    void singleAiButtonChoosesModeFromDraftAndOnlyInsertsSelectedSuggestion(String text, AiAssistMode mode) throws Exception {
        fx(() -> {
            draft().setText(text);
            assertNull(root.lookup("#aiRefineButton"));
            ((Button) root.lookup("#aiAssistantButton")).fire();
            return null;
        });
        awaitFx(() -> aiRequest != null && popupNode("#aiSuggestions") != null
                && ((VBox) popupNode("#aiSuggestions")).getChildren().size() == 3);
        awaitFx(() -> {
            var options = popupNode("#aiSuggestions");
            return options.lookupAll(".chat-ai-option").stream().allMatch(option ->
                    option.localToScene(option.getBoundsInLocal()).getMaxY() <= options.getScene().getHeight());
        });
        assertEquals(mode, aiRequest.mode());
        assertEquals(text, aiRequest.draft());
        assertEquals(List.of("Existing message"), aiRequest.contextMessages().stream().map(AiAssistContextMessageDto::text).toList());
        fx(() -> {
            assertEquals(text, draft().getText());
            ((Button) popupNode("#aiSuggestions").lookup(".chat-ai-option")).fire();
            assertEquals("AI one", draft().getText());
            assertEquals(1, ((VBox) root.lookup("#messageRows")).getChildren().size(), "Selecting AI must not send a message");
            return null;
        });
    }

    @Test
    void aiWithoutContextRequiresDraftButCanStillRefine() throws Exception {
        latestMessages = List.of();
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> ((VBox) root.lookup("#messageRows")).getChildren().isEmpty());
        fx(() -> {
            draft().setText("   ");
            assertTrue(root.lookup("#aiAssistantButton").isDisabled());
            assertNull(aiRequest);
            draft().setText("Rewrite this draft");
            assertFalse(root.lookup("#aiAssistantButton").isDisabled());
            ((Button) root.lookup("#aiAssistantButton")).fire();
            return null;
        });
        awaitFx(() -> aiRequest != null);
        assertEquals(AiAssistMode.REFINE, aiRequest.mode());
        assertTrue(aiRequest.contextMessages().isEmpty());
    }

    @Test
    void aiErrorKeepsDraftAndManualChatAvailable() throws Exception {
        aiError = ErrorCode.RATE_LIMITED;
        fx(() -> { ((Button) root.lookup("#aiAssistantButton")).fire(); return null; });
        awaitFx(() -> popupNode("#aiError") instanceof Label error && error.isVisible());
        fx(() -> {
            assertEquals("Unsent draft", draft().getText());
            assertFalse(draft().isDisabled());
            assertFalse(root.lookup("#sendMessage").isDisabled());
            return null;
        });
    }

    @Test
    void lostConversationPermissionCancelsAiAndDisablesCompose() throws Exception {
        aiError = ErrorCode.BLOCKED_BY_RELATIONSHIP;
        fx(() -> { ((Button) root.lookup("#aiAssistantButton")).fire(); return null; });
        awaitFx(() -> draft().isDisabled());
        fx(() -> {
            assertEquals("Unsent draft", draft().getText());
            assertTrue(root.lookup("#sendMessage").isDisabled());
            assertTrue(root.lookup("#aiAssistantButton").isDisabled());
            assertNull(popupNode("#aiAssistant"));
            return null;
        });
    }

    @Test
    void changingDraftDiscardsPendingAiResult() throws Exception {
        aiGate = new CountDownLatch(1);
        fx(() -> { ((Button) root.lookup("#aiAssistantButton")).fire(); return null; });
        awaitFx(() -> aiRequest != null);
        fx(() -> { draft().setText("New draft while waiting"); return null; });
        aiGate.countDown();
        assertTrue(aiResponded.await(5, TimeUnit.SECONDS));
        awaitFx(() -> popupNode("#aiAssistant") == null);
        fx(() -> { assertEquals("New draft while waiting", draft().getText()); return null; });
    }

    @Test
    void changingConversationDiscardsPendingAiResult() throws Exception {
        includeOtherConversation = true;
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> conversations().getItems().size() == 2);
        aiGate = new CountDownLatch(1);
        fx(() -> { ((Button) root.lookup("#aiAssistantButton")).fire(); return null; });
        awaitFx(() -> aiRequest != null);
        fx(() -> { conversations().getSelectionModel().select(1); return null; });
        awaitFx(() -> root.lookup("#message-" + OTHER_MESSAGE) != null);
        fx(() -> { draft().setText("Draft for other conversation"); return null; });
        aiGate.countDown();
        assertTrue(aiResponded.await(5, TimeUnit.SECONDS));
        fx(() -> {
            assertNull(popupNode("#aiAssistant"));
            assertEquals("Draft for other conversation", draft().getText());
            assertEquals(OTHER_CONVERSATION, conversations().getSelectionModel().getSelectedItem().id());
            return null;
        });
    }

    @Test
    void aiContextUsesLatestFiftyReadableStoredMessagesOnly() throws Exception {
        var original = latestMessages.getFirst();
        var recent = new java.util.ArrayList<MessageDto>();
        for (int index = 0; index < 48; index++) recent.add(new MessageDto(index == 0 ? MESSAGE : UUID.randomUUID(),
                CONVERSATION, USER, original.createdAt().plusSeconds(index), "valid " + index,
                null, null, null, MessageDeliveryState.STORED));
        recent.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER, original.createdAt().plusSeconds(49),
                "pending", null, null, null, MessageDeliveryState.PENDING));
        recent.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER, original.createdAt().plusSeconds(50),
                "failed", null, null, null, MessageDeliveryState.FAILED));
        latestMessages = List.copyOf(recent);
        var older = new java.util.ArrayList<MessageDto>();
        for (int index = -8; index < 0; index++) older.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER,
                original.createdAt().plusSeconds(index), "valid " + index, null, null, null, MessageDeliveryState.STORED));
        older.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER, original.createdAt().minusSeconds(9),
                null, null, null, Instant.now(), MessageDeliveryState.RECALLED));
        older.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER, original.createdAt().minusSeconds(10),
                null, "unreadable", java.util.Map.of("epochId", UUID.randomUUID().toString()), null, MessageDeliveryState.STORED));
        older.add(new MessageDto(UUID.randomUUID(), UUID.randomUUID(), USER, original.createdAt().plusSeconds(100),
                "another conversation", null, null, null, MessageDeliveryState.STORED));
        olderMessages = List.copyOf(older);
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> ((VBox) root.lookup("#messageRows")).getChildren().size() == 50 && !root.lookup("#loadOlderMessages").isDisabled());
        fx(() -> { ((Button) root.lookup("#loadOlderMessages")).fire(); return null; });
        awaitFx(() -> ((VBox) root.lookup("#messageRows")).getChildren().size() == 61);
        fx(() -> { ((Button) root.lookup("#aiAssistantButton")).fire(); return null; });
        awaitFx(() -> aiRequest != null);
        assertEquals(50, aiRequest.contextMessages().size());
        assertEquals("valid -2", aiRequest.contextMessages().getFirst().text());
        assertEquals("valid 47", aiRequest.contextMessages().getLast().text());
        assertTrue(aiRequest.contextMessages().stream().allMatch(message -> message.text().startsWith("valid ")));
    }

    private javafx.scene.Node popupNode(String selector) {
        return Window.getWindows().stream().filter(window -> window != stage && window.isShowing())
                .map(window -> window.getScene().getRoot().lookup(selector)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
    }

    @Test
    void nearEndSearchHitKeepsPositionUntilLatestIsClicked() throws Exception {
        loadLongHistory();
        anchorMessages = latestMessages;
        openSearchHit(false);
        assertRealtimeWaitsForLatestClick();
        assertRealtimeMessageAppears();
    }

    @Test
    void pagingNewerToEndStillWaitsForLatestClick() throws Exception {
        openSearchHit(true);
        fx(() -> { ((Button) root.lookup("#loadNewerMessages")).fire(); return null; });
        awaitFx(() -> !root.lookup("#loadNewerMessages").isVisible()
                && !root.lookup("#loadLatestMessages").isDisabled());
        fx(() -> { ((Button) root.lookup("#loadOlderMessages")).fire(); return null; });
        awaitFx(() -> !root.lookup("#loadOlderMessages").isVisible()
                && !root.lookup("#loadLatestMessages").isDisabled());
        assertRealtimeWaitsForLatestClick();
        assertRealtimeMessageAppears();
    }

    @Test
    void olderSearchHitKeepsPositionUntilLatestIsClicked() throws Exception {
        openSearchHit(true);
        assertRealtimeWaitsForLatestClick();
        assertRealtimeMessageAppears();
    }

    @Test
    void activeSearchWithoutOpeningResultWaitsForLatestClick() throws Exception {
        loadLongHistory();
        runSearch();
        assertRealtimeWaitsForLatestClick();
        assertRealtimeMessageAppears();
    }

    @Test
    void scrollingShowsArrowAndPeerMessageShowsAlert() throws Exception {
        loadLongHistory();
        fx(() -> { ((ScrollPane) root.lookup("#historyScroll")).setVvalue(0.25); return null; });
        awaitFx(() -> root.lookup("#loadLatestMessages").isVisible());
        assertRealtimeWaitsForLatestClick();
        assertRealtimeMessageAppears();
    }

    @Test
    void arrowReturnsToLatestWithoutAnyNewMessage() throws Exception {
        loadLongHistory();
        fx(() -> { ((ScrollPane) root.lookup("#historyScroll")).setVvalue(0.25); return null; });
        awaitFx(() -> root.lookup("#loadLatestMessages").isVisible());
        fx(() -> {
            assertFalse(root.lookup("#newMessagesAlert").isVisible());
            ((Button) root.lookup("#loadLatestMessages")).fire();
            return null;
        });
        awaitFx(() -> ((ScrollPane) root.lookup("#historyScroll")).getVvalue() == 1
                && !root.lookup("#loadLatestMessages").isVisible());
        fx(() -> { assertFalse(root.lookup("#newMessagesAlert").isVisible()); return null; });
    }

    @ParameterizedTest
    @CsvSource({"self", "other-conversation"})
    void ownMessagesAndOtherConversationsDoNotShowLatest(String source) throws Exception {
        loadLongHistory();
        fx(() -> { ((ScrollPane) root.lookup("#historyScroll")).setVvalue(0.25); return null; });
        boolean self = source.equals("self");
        pushRealtimeMessage(self ? CONVERSATION : OTHER_CONVERSATION, self ? USER : UUID.randomUUID());
        fx(() -> { assertFalse(root.lookup("#newMessagesAlert").isVisible()); return null; });
    }

    @Test
    void peerMessageAtLatestAppearsWithoutShowingLatestButton() throws Exception {
        loadLongHistory();
        assertRealtimeMessageAppears();
        fx(() -> {
            assertFalse(root.lookup("#loadLatestMessages").isVisible());
            assertFalse(root.lookup("#newMessagesAlert").isVisible());
            return null;
        });
    }

    private void loadLongHistory() throws Exception {
        var original = latestMessages.getFirst();
        var history = new java.util.ArrayList<MessageDto>();
        history.add(original);
        for (int index = 1; index < 20; index++) {
            history.add(new MessageDto(UUID.randomUUID(), CONVERSATION, USER,
                    original.createdAt().plusSeconds(index), "History message " + index,
                    null, null, null, MessageDeliveryState.STORED));
        }
        latestMessages = List.copyOf(history);
        fx(() -> { ((Button) root.lookup("#refreshConversations")).fire(); return null; });
        awaitFx(() -> ((VBox) root.lookup("#messageRows")).getChildren().size() == 20
                && !root.lookup("#loadLatestMessages").isDisabled());
        fx(() -> {
            root.applyCss();
            root.layout();
            ((ScrollPane) root.lookup("#historyScroll")).setVvalue(1);
            return null;
        });
    }

    private void assertRealtimeWaitsForLatestClick() throws Exception {
        // Drain the search highlight's deferred scroll before recording the viewport.
        fx(() -> { root.applyCss(); root.layout(); return null; });
        double previousScroll = fx(() -> ((ScrollPane) root.lookup("#historyScroll")).getVvalue());
        var previousRow = fx(() -> root.lookup("#message-" + MESSAGE));
        fx(() -> {
            assertFalse(root.lookup("#newMessagesAlert").isVisible(), "Scrolling or searching alone must not show the new-message alert");
            return null;
        });
        UUID incoming = pushRealtimeMessage();
        awaitFx(() -> !root.lookup("#loadLatestMessages").isDisabled());
        fx(() -> {
            root.applyCss();
            root.layout();
            assertEquals(previousScroll, ((ScrollPane) root.lookup("#historyScroll")).getVvalue(), 0.001,
                    "Incoming messages must not move the viewport while reading history/search");
            assertSame(previousRow, root.lookup("#message-" + MESSAGE), "Keep the currently displayed history");
            assertNull(root.lookup("#message-" + incoming), "Only load new messages after Latest is clicked");
            return null;
        });
        assertLatestButtonVisible();
        fx(() -> { ((Button) root.lookup("#loadLatestMessages")).fire(); return null; });
        awaitFx(() -> root.lookup("#message-" + incoming) != null
                && ((ScrollPane) root.lookup("#historyScroll")).getVvalue() == 1
                && !root.lookup("#loadLatestMessages").isVisible()
                && !root.lookup("#newMessagesAlert").isVisible());
    }

    private void assertLatestButtonVisible() throws Exception {
        fx(() -> {
            root.applyCss();
            root.layout();
            var button = (Button) root.lookup("#loadLatestMessages");
            assertTrue(button.isVisible(), "The arrow returns to the latest message");
            assertNotNull(button.getGraphic());
            assertTrue(button.getText() == null || button.getText().isEmpty());
            var alert = assertInstanceOf(Label.class, root.lookup("#newMessagesAlert"));
            assertTrue(alert.isVisible());
            assertEquals("Tin mới nhất", alert.getText());
            assertTrue(alert.isMouseTransparent(), "The alert must not receive clicks");
            assertFalse(alert.isFocusTraversable());
            assertTrue(button.isManaged());
            assertFalse(button.isDisabled());
            for (javafx.scene.Node node = button; node != null; node = node.getParent()) {
                assertTrue(node.isVisible(), "Button ancestors must be visible");
            }
            var bounds = button.localToScene(button.getBoundsInLocal());
            assertTrue(bounds.getWidth() > 0 && bounds.getHeight() > 0);
            assertTrue(bounds.getMinX() >= 0 && bounds.getMaxX() <= root.getScene().getWidth());
            assertTrue(bounds.getMinY() >= 0 && bounds.getMaxY() <= root.getScene().getHeight());
            var sendBounds = root.lookup("#sendMessage").localToScene(root.lookup("#sendMessage").getBoundsInLocal());
            var historyBounds = button.getParent().localToScene(button.getParent().getLayoutBounds());
            assertEquals((historyBounds.getMinX() + historyBounds.getMaxX()) / 2,
                    (bounds.getMinX() + bounds.getMaxX()) / 2, 1, "Arrow must be centered in the chat history");
            var alertBounds = alert.localToScene(alert.getBoundsInLocal());
            assertEquals(sendBounds.getMaxX(), alertBounds.getMaxX(), 1, "New-message alert stays at the right edge");
            assertTrue(alertBounds.getMaxY() < sendBounds.getMinY());
            assertTrue(bounds.getMaxY() < sendBounds.getMinY(), "Latest button must sit above Send");
            assertTrue(sendBounds.getMinY() - bounds.getMaxY() <= 48, "Latest button must stay close to Send");
            return null;
        });
    }

    private void runSearch() throws Exception {
        fx(() -> {
            var filter = (TextField) root.lookup("#conversationFilter");
            filter.setText("Existing");
            filter.fireEvent(new javafx.event.ActionEvent());
            return null;
        });
        awaitFx(() -> root.lookup("#globalSearch").isVisible()
                && root.lookup("#global-hit-" + MESSAGE) != null);
    }

    private void openSearchHit(boolean hasMoreNewer) throws Exception {
        anchorHasMoreNewer = hasMoreNewer;
        runSearch();
        fx(() -> {
            ((Button) root.lookup("#global-hit-" + MESSAGE)).fire();
            return null;
        });
        awaitFx(() -> {
            var row = root.lookup("#message-" + MESSAGE);
            return row != null && row.getStyleClass().contains("chat-search-highlight")
                    && !root.lookup("#loadLatestMessages").isDisabled();
        });
    }

    private void assertRealtimeMessageAppears() throws Exception {
        UUID incoming = pushRealtimeMessage();
        awaitFx(() -> root.lookup("#message-" + incoming) != null);
    }

    private UUID pushRealtimeMessage() throws Exception {
        return pushRealtimeMessage(CONVERSATION, UUID.randomUUID());
    }

    private UUID pushRealtimeMessage(UUID conversation, UUID sender) throws Exception {
        var incoming = new MessageDto(UUID.randomUUID(), conversation, sender,
                latestMessages.getLast().createdAt().plusSeconds(1),
                "Realtime after search", null, null, null, MessageDeliveryState.STORED);
        if (conversation.equals(CONVERSATION)) {
            var history = new java.util.ArrayList<>(latestMessages);
            history.add(incoming);
            latestMessages = List.copyOf(history);
        }
        var delivered = new CountDownLatch(1);
        java.util.function.Consumer<SocketEvent<tools.jackson.databind.JsonNode>> listener = event -> {
            if (event.eventType() == SocketEventType.MESSAGE_CREATED) Platform.runLater(delivered::countDown);
        };
        service.addListener(listener);
        try {
            SocketFrameCodec.writeFrame(socketOutput, MAPPER.writeValueAsString(SocketEvent.sequenced(
                    SocketEventType.MESSAGE_CREATED, UUID.randomUUID(), ++eventSequence, null, Instant.now(),
                    MAPPER.valueToTree(incoming))));
            assertTrue(delivered.await(5, TimeUnit.SECONDS));
        } finally {
            service.removeListener(listener);
        }
        return incoming.id();
    }

    private DialogPane openDialog(String username) throws Exception {
        return fx(() -> {
            ((Button) root.lookup("#newDirectChat")).fire();
            var pane = Window.getWindows().stream().filter(window -> window != stage && window.isShowing())
                    .map(window -> window.getScene().getRoot()).filter(DialogPane.class::isInstance)
                    .map(DialogPane.class::cast).findFirst().orElseThrow();
            ((TextField) pane.lookup("#directPeerUsername")).setText(username);
            return pane;
        });
    }

    private void assertCurrentChatUnchanged() {
        assertEquals(CONVERSATION, conversations().getSelectionModel().getSelectedItem().id());
        assertEquals("Existing peer", ((Label) root.lookup("#conversationTitle")).getText());
        assertEquals(1, ((VBox) root.lookup("#messageRows")).getChildren().size());
        assertNotNull(root.lookup("#message-" + MESSAGE));
        assertEquals("Unsent draft", draft().getText());
        assertFalse(draft().isDisabled());
        assertFalse(root.lookup("#sendMessage").isDisabled());
    }

    @SuppressWarnings("unchecked")
    private ListView<ConversationSummaryDto> conversations() {
        return (ListView<ConversationSummaryDto>) root.lookup("#conversationItems");
    }

    private TextArea draft() {
        return (TextArea) root.lookup("#draftField");
    }

    private static tools.jackson.databind.JsonNode nextNonTypingFrame(DataInputStream input) throws Exception {
        var frame = MAPPER.readTree(SocketFrameCodec.readFrame(input));
        while ("typing.update".equals(frame.path("type").asString())) {
            frame = MAPPER.readTree(SocketFrameCodec.readFrame(input));
        }
        return frame;
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void awaitFx(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (fx(condition)) return;
            Thread.sleep(25);
        }
        fail("Expected UI state did not arrive");
    }
}

/** Runs headless, independently of the JavaFX fixture above. */
class TypingTrackerTest {
    private final DirectChatWorkspace.TypingTracker tracker = new DirectChatWorkspace.TypingTracker();
    private final UUID chat = UUID.randomUUID();
    private final UUID self = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-16T10:00:00Z");

    @Test void refreshPreservesOrderAndExpiryRemovesOnlyStaleTypists() {
        tracker.update(new SocketTypingChangedPayload(chat, self, "Tôi", true, now.plusSeconds(5)), self);
        tracker.update(new SocketTypingChangedPayload(chat, first, "Minh Anh", true, now.plusSeconds(5)), self);
        tracker.update(new SocketTypingChangedPayload(chat, second, "Tuấn Kiệt", true, now.plusSeconds(6)), self);
        tracker.update(new SocketTypingChangedPayload(chat, first, "Minh Anh", true, now.plusSeconds(8)), self);
        assertEquals(now.plusSeconds(6), tracker.expire(now.plusSeconds(5)).orElseThrow());
        assertEquals(List.of("Minh Anh", "Tuấn Kiệt"), tracker.names(chat));
        assertEquals(now.plusSeconds(8), tracker.expire(now.plusSeconds(6)).orElseThrow());
        assertEquals(List.of("Minh Anh"), tracker.names(chat));
        assertTrue(tracker.expire(now.plusSeconds(8)).isEmpty());
        assertTrue(tracker.names(chat).isEmpty());
    }

    @Test void messageAndStopOnlyClearMatchingSenderAndConversation() {
        var other = UUID.randomUUID();
        tracker.update(new SocketTypingChangedPayload(chat, first, "Minh Anh", true, now.plusSeconds(5)), self);
        tracker.update(new SocketTypingChangedPayload(other, first, "Minh Anh", true, now.plusSeconds(5)), self);
        tracker.update(new SocketTypingChangedPayload(chat, second, "Tuấn Kiệt", true, now.plusSeconds(5)), self);
        assertEquals(Set.of(chat, other), tracker.conversationIds());
        assertTrue(tracker.messageCreated(chat, first));
        assertEquals(Set.of(chat, other), tracker.conversationIds());
        assertEquals(List.of("Tuấn Kiệt"), tracker.names(chat));
        tracker.update(new SocketTypingChangedPayload(chat, second, "Tuấn Kiệt", false, null), self);
        assertTrue(tracker.names(chat).isEmpty());
        assertEquals(List.of("Minh Anh"), tracker.names(other));
        assertEquals(Set.of(other), tracker.conversationIds());
        tracker.clear(other);
        assertTrue(tracker.conversationIds().isEmpty());
        assertTrue(tracker.expire(now).isEmpty());
    }
}
