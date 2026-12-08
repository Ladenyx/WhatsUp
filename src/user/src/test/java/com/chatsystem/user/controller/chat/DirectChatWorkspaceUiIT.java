package com.chatsystem.user.controller.chat;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Run separately from other JavaFX test classes because the toolkit cannot be restarted. */
@EnabledIfSystemProperty(named = "chatsystem.uiTests", matches = "true")
class DirectChatWorkspaceUiIT {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID MESSAGE = UUID.randomUUID();
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private HttpServer server;
    private UserChatService service;
    private ViewNavigator navigator;
    private DirectChatWorkspace controller;
    private BorderPane root;
    private Stage stage;
    private volatile ErrorCode responseError;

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
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var now = Instant.now();
        var summary = new ConversationSummaryDto(CONVERSATION, ConversationType.DIRECT, "Existing peer",
                UUID.randomUUID(), PresenceStatus.OFFLINE, false, 0, 2, "Existing message", now, now, null);
        var message = new MessageDto(MESSAGE, CONVERSATION, USER, now, "Existing message",
                null, null, null, MessageDeliveryState.STORED);
        server.createContext("/api/v1/conversations", exchange -> {
            Object response;
            int status = 200;
            if (exchange.getRequestURI().getPath().endsWith("/direct")) {
                exchange.getRequestBody().readAllBytes();
                var error = responseError;
                response = error == null ? new DirectConversationResponse(CONVERSATION)
                        : ApiError.of(error, "Open failed: " + error, now, "/api/v1/conversations/direct", "test");
                if (error != null) status = error.defaultStatus();
            } else if (exchange.getRequestURI().getPath().endsWith("/messages")) {
                response = new MessageWindowResponse(List.of(message), null, false, null, false, null);
            } else {
                response = new CursorPage<>(List.of(summary), null, false);
            }
            byte[] bytes = MAPPER.writeValueAsBytes(response);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        service = new UserChatService(new ClientConfig(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "127.0.0.1", 1,
                Duration.ofSeconds(1), Duration.ofSeconds(3), null, null));
        service.session().updateSession("test-token", new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT,
                now, new AuthenticatedUserSummary(USER, "self", "Self", "self@example.test",
                UserRole.USER, AccountStatus.ACTIVE, true)));
        fx(() -> {
            UserApplication.configureClient();
            navigator = UserApplication.createNavigator();
            root = FXMLLoader.load(UserApplication.class.getResource(
                    "/com/chatsystem/user/fxml/messaging/conversations.fxml"));
            controller = new DirectChatWorkspace(service, navigator, root);
            stage = new Stage();
            stage.setScene(new Scene(root, 1200, 720));
            stage.show();
            controller.enter();
            return null;
        });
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
            if (service != null) service.close();
            if (server != null) server.stop(0);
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
        fx(() -> { navigator.navigate(UserViews.CONTACTS); return null; });
        var pane = openDialog("peer");
        fx(() -> { ((Button) pane.lookup("#openDirectChat")).fire(); return null; });
        awaitFx(() -> navigator.currentViewProperty().get().equals(UserViews.SIGN_IN));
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
