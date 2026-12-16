package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.desktop.client.ApiClientException;
import com.chatsystem.desktop.client.ClientConfig;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Small smoke test against a running server and disposable PostgreSQL with demo seed. */
@EnabledIfSystemProperty(named="chatsystem.liveTests", matches="true")
class UserChatServiceLiveTest {
    // All tests use the same seeded accounts. Keep one INITIAL identity per user, not a new pending device per test.
    @org.junit.jupiter.api.io.TempDir static java.nio.file.Path keys;
    private static String previousRoot;

    @org.junit.jupiter.api.BeforeAll
    static void useTestDevices() {
        previousRoot = System.setProperty("chatsystem.keys.dir", keys.resolve("primary").toString());
    }

    @org.junit.jupiter.api.AfterAll
    static void restoreRoot() {
        if (previousRoot == null) System.clearProperty("chatsystem.keys.dir");
        else System.setProperty("chatsystem.keys.dir", previousRoot);
    }

    @Test
    @EnabledIfSystemProperty(named="chatsystem.uiTests", matches="true")
    void loginAndSendFromDesktopScreen() throws Exception {
        var ready = new CountDownLatch(1);
        javafx.application.Platform.startup(() -> {
            javafx.application.Platform.setImplicitExit(false);
            ready.countDown();
        });
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        System.setProperty("chatsystem.mock", "false");
        com.chatsystem.user.UserApplication.configureClient();
        var navigator = fx(com.chatsystem.user.UserApplication::createNavigator);
        var stage = fx(() -> {
            var window = new javafx.stage.Stage();
            window.setScene(new javafx.scene.Scene(navigator.getRoot(), 1200, 720));
            window.show();
            return window;
        });
        try {
            fx(() -> {
                ((javafx.scene.control.TextField) navigator.getRoot().lookup("#authSignInUsername")).setText("user01");
                ((javafx.scene.control.PasswordField) navigator.getRoot().lookup("#authSignInPassword")).setText("User@123");
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#authSignInSubmit")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookup("#newDirectChat") != null);
            var auth = com.chatsystem.user.UserApplication.getAuthService(navigator).orElseThrow();
            assertSame(auth.sessionStore(), com.chatsystem.user.UserApplication.getChatService().session());
            assertEquals("user01", auth.getProfile().get(10, TimeUnit.SECONDS).username());
            assertEquals("@user01", fx(() -> ((javafx.scene.control.Label) navigator.getRoot().lookup("#signedInAccount")).getText()));
            assertTrue(fx(() -> stage.getTitle().contains("@user01")));
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#newDirectChat")).fire(); return null; });
            awaitFx(() -> windowNode("#directPeerUsername") != null);
            fx(() -> {
                ((javafx.scene.control.TextField) windowNode("#directPeerUsername")).setText("user02");
                ((javafx.scene.control.Button) windowNode("#openDirectChat")).fire();
                return null;
            });
            awaitFx(() -> !((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).isDisabled());
            assertNotNull(fx(() -> navigator.getRoot().lookup("#normalHeader")), "Live chat reuses the Version 1 FXML header");
            assertNotNull(fx(() -> navigator.getRoot().lookup("#conversationAvatar")));
            String text = "Desktop smoke " + UUID.randomUUID();
            fx(() -> {
                ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).setText(text);
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#sendMessage")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookupAll(".label").stream()
                    .filter(node -> node instanceof javafx.scene.control.Label)
                    .map(node -> ((javafx.scene.control.Label) node).getText()).anyMatch(text::equals));
            awaitFx(() -> ((javafx.scene.layout.VBox) navigator.getRoot().lookup("#messageRows")).getChildren().stream()
                    .anyMatch(row -> row.lookupAll(".label").stream().anyMatch(label ->
                            label instanceof javafx.scene.control.Label value && text.equals(value.getText()))
                            && row.lookupAll(".label").stream().anyMatch(label ->
                            label instanceof javafx.scene.control.Label value && value.getText().contains("Đã lưu"))));
            assertTrue(fx(() -> navigator.getRoot().lookupAll(".chat-message-row").size() > 0));
            assertTrue(fx(() -> navigator.getRoot().lookupAll(".conversation-cell").size() > 0));
            screenshot(stage, "direct");
            verifyAiModes(navigator, stage, "direct");
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#conversationInfo")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#searchInConversation") != null);
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#searchInConversation")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#conversationSearchField") != null);
            fx(() -> {
                var field = (javafx.scene.control.TextField) navigator.getRoot().lookup("#conversationSearchField");
                field.setText(text);
                field.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookupAll(".chat-search-result").stream()
                    .anyMatch(node -> node.getId() != null && node.getId().startsWith("drawer-hit-")));
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#drawerClose")).fire(); return null; });
            fx(() -> {
                var filter = (javafx.scene.control.TextField) navigator.getRoot().lookup("#conversationFilter");
                filter.setText(text);
                filter.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookup("#globalSearch").isVisible()
                    && navigator.getRoot().lookupAll(".chat-search-result").stream()
                    .anyMatch(node -> node.getId() != null && node.getId().startsWith("global-hit-")));
            UUID messageId = fx(() -> {
                var hit = (javafx.scene.control.Button) navigator.getRoot().lookupAll(".chat-search-result").stream()
                        .filter(node -> node.getId() != null && node.getId().startsWith("global-hit-"))
                        .findFirst().orElseThrow();
                UUID id = UUID.fromString(hit.getId().substring("global-hit-".length()));
                hit.fire();
                return id;
            });
            awaitFx(() -> {
                var row = navigator.getRoot().lookup("#message-" + messageId);
                return row != null && row.getStyleClass().contains("chat-search-highlight");
            });
            fx(() -> {
                var more = (javafx.scene.control.Button) navigator.getRoot().lookup("#message-" + messageId).lookup(".chat-message-more");
                more.fire(); more.getContextMenu().getItems().getFirst().fire(); more.getContextMenu().hide();
                return null;
            });
            fx(() -> {
                ((javafx.scene.control.CheckBox) navigator.getRoot().lookup("#select-message-" + messageId)).fire();
                ((javafx.scene.control.CheckBox) navigator.getRoot().lookup("#select-message-" + messageId)).fire();
                return null;
            });
            var deleteButton = fx(() -> (javafx.scene.control.Button) navigator.getRoot().lookup("#deleteSelectedMessages"));
            confirmButton(deleteButton, false);
            assertNotNull(fx(() -> navigator.getRoot().lookup("#message-" + messageId)));
            confirmButton(deleteButton, true);
            awaitFx(() -> navigator.getRoot().lookup("#message-" + messageId) == null);
            awaitFx(() -> navigator.getRoot().lookup("#global-hit-" + messageId) == null
                    && navigator.getRoot().lookup("#globalSearchEmpty") != null);
            var client = com.chatsystem.user.UserApplication.getChatService();
            UUID conversation = client.openDirect(null, "user02").get(10, TimeUnit.SECONDS);
            var extra = client.send(new SendMessageRequest(UUID.randomUUID(), conversation,
                    "UI clear history", null, null)).get(10, TimeUnit.SECONDS);
            awaitFx(() -> navigator.getRoot().lookup("#message-" + extra.id()) != null);
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#exitSelectionMode")).fire();
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#conversationInfo")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#clearConversationHistory") != null);
            awaitFx(() -> navigator.getRoot().lookup("#drawer").getTranslateX() == 0);
            assertEquals("Thông tin đoạn chat", fx(() -> ((javafx.scene.control.Label)
                    navigator.getRoot().lookup("#drawerHeading")).getText()));
            screenshot(stage, "direct-info");
            confirmButton(fx(() -> (javafx.scene.control.Button) navigator.getRoot().lookup("#clearConversationHistory")), true);
            awaitFx(() -> navigator.getRoot().lookup("#message-" + extra.id()) == null);
            assertTrue(client.history(conversation, null).get(10, TimeUnit.SECONDS).items().isEmpty());
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#drawerClose")).fire(); return null; });
            var eligible = client.groupCandidates(null).get(10, TimeUnit.SECONDS);
            UUID userB = eligible.stream().filter(user -> user.username().equals("user02")).findFirst().orElseThrow().userId();
            UUID userC = eligible.stream().filter(user -> user.username().equals("user03")).findFirst().orElseThrow().userId();
            String groupName = "UI group " + UUID.randomUUID().toString().substring(0, 8);
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#createGroup")).fire(); return null; });
            awaitFx(() -> windowNode("#group-candidate-" + userB) != null);
            fx(() -> {
                ((javafx.scene.control.TextField) windowNode("#groupNameField")).setText(groupName);
                ((javafx.scene.control.CheckBox) windowNode("#group-candidate-" + userB)).fire();
                ((javafx.scene.control.Button) windowNode("#groupFormSubmit")).fire();
                return null;
            });
            awaitFx(() -> ((javafx.scene.control.Label) navigator.getRoot().lookup("#conversationTitle")).getText().startsWith(groupName));
            awaitFx(() -> !((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).isDisabled());
            String groupText = "Encrypted UI " + UUID.randomUUID();
            fx(() -> {
                ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).setText(groupText);
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#sendMessage")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookupAll(".label").stream().anyMatch(node ->
                    node instanceof javafx.scene.control.Label label && groupText.equals(label.getText())));
            awaitFx(() -> ((javafx.scene.layout.VBox) navigator.getRoot().lookup("#messageRows")).getChildren().stream()
                    .anyMatch(row -> row.lookupAll(".label").stream().anyMatch(node -> node instanceof javafx.scene.control.Label label
                            && groupText.equals(label.getText())) && row.lookupAll(".label").stream().anyMatch(node ->
                            node instanceof javafx.scene.control.Label label && label.getText().contains("Đã lưu"))));
            fx(() -> {
                var list = (javafx.scene.control.ListView<com.chatsystem.common.dto.messaging.ConversationSummaryDto>) navigator.getRoot().lookup("#conversationItems");
                list.getSelectionModel().select(list.getItems().stream().filter(row -> row.id().equals(conversation)).findFirst().orElseThrow());
                var filter = (javafx.scene.control.TextField) navigator.getRoot().lookup("#conversationFilter");
                filter.setText(groupText);
                filter.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookupAll(".chat-search-result").stream()
                    .anyMatch(node -> node.getId() != null && node.getId().startsWith("global-hit-")));
            UUID groupMessage = fx(() -> {
                var hit = (javafx.scene.control.Button) navigator.getRoot().lookupAll(".chat-search-result").stream()
                        .filter(node -> node.getId() != null && node.getId().startsWith("global-hit-"))
                        .findFirst().orElseThrow();
                UUID id = UUID.fromString(hit.getId().substring("global-hit-".length()));
                hit.fire();
                return id;
            });
            awaitFx(() -> navigator.getRoot().lookup("#message-" + groupMessage) != null
                    && navigator.getRoot().lookup("#message-" + groupMessage).getStyleClass().contains("chat-search-highlight"));
            UUID groupId = fx(() -> ((com.chatsystem.common.dto.messaging.ConversationSummaryDto)
                    ((javafx.scene.control.ListView<?>) navigator.getRoot().lookup("#conversationItems"))
                            .getSelectionModel().getSelectedItem()).id());
            verifyAiModes(navigator, stage, "encrypted-group");
            try (var peer = new UserChatService(ClientConfig.fromSystemPropertiesOrDefaults())) {
                peer.login("user02", "User@123").get(10, TimeUnit.SECONDS);
                peer.connect().get(10, TimeUnit.SECONDS);
                long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!peer.prepareGroup(groupId).get(10, TimeUnit.SECONDS) && System.nanoTime() < readyDeadline) Thread.sleep(50);
                assertTrue(peer.groupReady(groupId));
                assertFalse(fx(() -> navigator.getRoot().lookup("#newMessagesAlert").isVisible()), "Searching alone must not show a new-message alert");
                UUID incoming = UUID.randomUUID();
                var delivered = new CompletableFuture<Void>();
                java.util.function.Consumer<com.chatsystem.common.socket.SocketEvent<tools.jackson.databind.JsonNode>> listener = event -> {
                    if (event.eventType() == SocketEventType.MESSAGE_CREATED && incoming.toString().equals(event.payload().path("id").asText()))
                        javafx.application.Platform.runLater(() -> delivered.complete(null));
                };
                client.addListener(listener);
                try {
                    peer.sendGroup(new SendMessageRequest(incoming, groupId, "New while searching " + UUID.randomUUID(), null, null))
                            .get(10, TimeUnit.SECONDS);
                    delivered.get(10, TimeUnit.SECONDS);
                } finally { client.removeListener(listener); }
                awaitFx(() -> !navigator.getRoot().lookup("#loadLatestMessages").isDisabled());
                awaitFx(() -> navigator.getRoot().lookup("#global-hit-" + groupMessage) != null);
                fx(() -> {
                    var row = navigator.getRoot().lookup("#message-" + groupMessage);
                    assertNotNull(row);
                    assertTrue(row.getStyleClass().contains("chat-search-highlight"), "Key refresh and incoming messages must keep the search anchor");
                    assertNull(navigator.getRoot().lookup("#message-" + incoming), "Wait for the user to choose Latest");
                    assertTrue(navigator.getRoot().lookup("#loadLatestMessages").isVisible());
                    var alert = assertInstanceOf(javafx.scene.control.Label.class, navigator.getRoot().lookup("#newMessagesAlert"));
                    assertTrue(alert.isVisible());
                    assertTrue(alert.isMouseTransparent());
                    return null;
                });
                screenshot(stage, "group-search-anchor");
                fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#loadLatestMessages")).fire(); return null; });
                awaitFx(() -> navigator.getRoot().lookup("#message-" + incoming) != null
                        && !navigator.getRoot().lookup("#loadLatestMessages").isVisible()
                        && !navigator.getRoot().lookup("#newMessagesAlert").isVisible());
                UUID clearedMessage = client.history(groupId, null).get(10, TimeUnit.SECONDS).items().getLast().id();
                fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#conversationInfo")).fire(); return null; });
                awaitFx(() -> navigator.getRoot().lookup("#liveGroupName") != null);
                awaitFx(() -> navigator.getRoot().lookup("#drawer").getTranslateX() == 0);
                var groupClear = fx(() -> (javafx.scene.control.Button) navigator.getRoot().lookup("#clearConversationHistory"));
                assertNotNull(groupClear, "Reuse the Version 1 clear-history action inside the group drawer");
                assertTrue(fx(() -> groupClear.getStyleClass().contains("chat-drawer-action")));
                assertNotNull(fx(groupClear::getGraphic));
                assertFalse(fx(groupClear::isDisabled));
                screenshot(stage, "group-actions");
                confirmButton(groupClear, false);
                assertTrue(client.history(groupId, null).get(10, TimeUnit.SECONDS).items().stream()
                        .anyMatch(message -> message.id().equals(clearedMessage)), "Cancel keeps group history");
                confirmButton(groupClear, true);
                awaitFx(() -> navigator.getRoot().lookup("#message-" + clearedMessage) == null);
                assertTrue(client.history(groupId, null).get(10, TimeUnit.SECONDS).items().isEmpty());
                assertTrue(client.groupReady(groupId), "Clearing group history keeps the sending key");
                assertTrue(peer.history(groupId, null).get(10, TimeUnit.SECONDS).items().stream()
                        .anyMatch(message -> message.id().equals(clearedMessage)), "Other members keep their history");
            }
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#drawerClose")).fire(); return null; });
            String afterClear = "Encrypted after UI clear " + UUID.randomUUID();
            fx(() -> {
                ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).setText(afterClear);
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#sendMessage")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookupAll(".label").stream().anyMatch(node ->
                    node instanceof javafx.scene.control.Label label && afterClear.equals(label.getText())));
            awaitFx(() -> client.history(groupId, null).get(10, TimeUnit.SECONDS).items().stream()
                    .anyMatch(message -> afterClear.equals(client.messageText(message))));
            assertEquals(1, client.history(groupId, null).get(10, TimeUnit.SECONDS).items().size());

            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#conversationInfo")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#liveGroupName") != null);
            awaitFx(() -> navigator.getRoot().lookup("#drawer").getTranslateX() == 0);
            screenshot(stage, "group");
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#renameConversationGroup")).fire(); return null; });
            awaitFx(() -> windowNode("#groupNameField") instanceof javafx.scene.control.TextField field && field.getText().equals(groupName));
            fx(() -> {
                ((javafx.scene.control.TextField) windowNode("#groupNameField")).setText(groupName + " renamed");
                ((javafx.scene.control.Button) windowNode("#groupFormSubmit")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookup("#liveGroupName") instanceof javafx.scene.control.Label label
                    && label.getText().equals(groupName + " renamed"));
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#addConversationMember")).fire(); return null; });
            awaitFx(() -> windowNode("#group-candidate-" + userC) != null);
            fx(() -> {
                ((javafx.scene.control.CheckBox) windowNode("#group-candidate-" + userC)).fire();
                ((javafx.scene.control.Button) windowNode("#groupFormSubmit")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookup("#group-member-" + userC) != null);
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#groupMemberActions-" + userB)).fire(); return null; });
            awaitFx(() -> windowNode("#grantGroupAdmin-" + userB) != null);
            fx(() -> { ((javafx.scene.control.Button) windowNode("#grantGroupAdmin-" + userB)).fire(); return null; });
            awaitFx(() -> windowNode("#grantGroupAdminSubmit") != null);
            fx(() -> { ((javafx.scene.control.Button) windowNode("#grantGroupAdminSubmit")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#member-role-" + userB) != null);
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#groupMemberActions-" + userC)).fire(); return null; });
            awaitFx(() -> windowNode("#removeGroupMember-" + userC) != null);
            fx(() -> { ((javafx.scene.control.Button) windowNode("#removeGroupMember-" + userC)).fire(); return null; });
            awaitFx(() -> windowNode("#removeGroupMemberSubmit") != null);
            fx(() -> { ((javafx.scene.control.Button) windowNode("#removeGroupMemberSubmit")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#group-member-" + userC) == null);
            var previousChat = com.chatsystem.user.UserApplication.getChatService();
            fx(() -> { ((javafx.scene.control.Button) navigator.getRoot().lookup("#signOut")).fire(); return null; });
            awaitFx(() -> navigator.getRoot().lookup("#authSignInUsername") != null);
            assertFalse(previousChat.session().isAuthenticated());
            assertNull(com.chatsystem.user.UserApplication.getChatService());
            fx(() -> {
                ((javafx.scene.control.TextField) navigator.getRoot().lookup("#authSignInUsername")).setText("user02");
                ((javafx.scene.control.PasswordField) navigator.getRoot().lookup("#authSignInPassword")).setText("User@123");
                ((javafx.scene.control.Button) navigator.getRoot().lookup("#authSignInSubmit")).fire();
                return null;
            });
            awaitFx(() -> navigator.getRoot().lookup("#signedInAccount") instanceof javafx.scene.control.Label label
                    && label.getText().equals("@user02"));
            assertNotSame(previousChat, com.chatsystem.user.UserApplication.getChatService());
            assertSame(auth.sessionStore(), com.chatsystem.user.UserApplication.getChatService().session());
            assertEquals("user02", auth.getProfile().get(10, TimeUnit.SECONDS).username());
        } finally {
            fx(() -> {
                com.chatsystem.user.UserApplication.signOut();
                navigator.close();
                stage.close();
                return null;
            });
            javafx.application.Platform.exit();
        }
    }

    private static void screenshot(javafx.stage.Stage stage, String name) throws Exception {
        screenshot(stage.getScene(), name);
    }

    private static void verifyAiModes(com.chatsystem.desktop.navigation.ViewNavigator navigator,
                                       javafx.stage.Stage stage, String name) throws Exception {
        for (var mode : List.of(com.chatsystem.common.domain.AiAssistMode.REFINE, com.chatsystem.common.domain.AiAssistMode.RECOMMEND)) {
            String draft = mode == com.chatsystem.common.domain.AiAssistMode.REFINE ? "AI smoke draft " + name : "";
            int rows = fx(() -> ((javafx.scene.layout.VBox) navigator.getRoot().lookup("#messageRows")).getChildren().size());
            fx(() -> {
                ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).setText(draft);
                var trigger = (javafx.scene.control.Button) navigator.getRoot().lookup("#aiAssistantButton");
                assertFalse(trigger.isDisabled());
                trigger.fire();
                // Desktop focus changes must not dismiss this network smoke test's popover.
                ((javafx.stage.PopupWindow) windowNode("#aiAssistant").getScene().getWindow()).setAutoHide(false);
                return null;
            });
            awaitFx(() -> {
                assertNotNull(windowNode("#aiAssistant"), "AI popover closed while waiting; draft unchanged: "
                        + draft.equals(((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).getText()));
                return windowNode("#aiError") != null || (windowNode("#aiSuggestions") != null
                        && windowNode("#aiSuggestions").lookupAll(".chat-ai-option").size() == 3);
            }, 20);
            fx(() -> {
                if (windowNode("#aiError") instanceof javafx.scene.control.Label error) fail(error.getText());
                return null;
            });
            awaitFx(() -> {
                var options = windowNode("#aiSuggestions");
                return options.lookupAll(".chat-ai-option").stream().allMatch(option ->
                        option.localToScene(option.getBoundsInLocal()).getMaxY() <= options.getScene().getHeight());
            });
            var popup = fx(() -> windowNode("#aiSuggestions").getScene());
            screenshot(stage, name + "-compose");
            screenshot(popup, name + "-" + mode.name().toLowerCase(java.util.Locale.ROOT));
            fx(() -> {
                assertEquals(draft, ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).getText());
                assertTrue(windowNode("#aiPrivacy").isVisible());
                var option = (javafx.scene.control.Button) windowNode("#aiSuggestions").lookup(".chat-ai-option");
                String suggestion = option.getText();
                option.fire();
                assertEquals(suggestion, ((javafx.scene.control.TextArea) navigator.getRoot().lookup("#draftField")).getText());
                assertEquals(rows, ((javafx.scene.layout.VBox) navigator.getRoot().lookup("#messageRows")).getChildren().size());
                assertNull(windowNode("#aiAssistant"));
                return null;
            });
        }
    }

    private static void screenshot(javafx.scene.Scene scene, String name) throws Exception {
        String directory = System.getProperty("chatsystem.uiScreenshotDir");
        if (directory == null) return;
        fx(() -> {
            var snapshot = scene.snapshot(null);
            var image = new java.awt.image.BufferedImage((int) snapshot.getWidth(), (int) snapshot.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
                image.setRGB(x, y, snapshot.getPixelReader().getArgb(x, y));
            var file = java.nio.file.Path.of(directory, name + ".png"); java.nio.file.Files.createDirectories(file.getParent());
            javax.imageio.ImageIO.write(image, "png", file.toFile()); return null;
        });
    }

    private static javafx.scene.Node windowNode(String selector) {
        return javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing)
                .map(window -> window.getScene().getRoot().lookup(selector)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static void confirmButton(javafx.scene.control.Button button, boolean accept) throws Exception {
        javafx.application.Platform.runLater(button::fire);
        awaitFx(() -> javafx.stage.Window.getWindows().stream().anyMatch(window -> window.isShowing()
                && window.getScene().getRoot() instanceof javafx.scene.control.DialogPane));
        fx(() -> {
            var dialog = (javafx.scene.control.DialogPane) javafx.stage.Window.getWindows().stream()
                    .filter(window -> window.isShowing() && window.getScene().getRoot() instanceof javafx.scene.control.DialogPane)
                    .findFirst().orElseThrow().getScene().getRoot();
            ((javafx.scene.control.Button) dialog.lookupButton(accept ? javafx.scene.control.ButtonType.OK
                    : javafx.scene.control.ButtonType.CANCEL)).fire();
            return null;
        });
    }

    private static <T> T fx(Callable<T> callable) throws Exception {
        var task = new FutureTask<>(callable);
        javafx.application.Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void awaitFx(Callable<Boolean> check) throws Exception {
        awaitFx(check, 10);
    }

    private static void awaitFx(Callable<Boolean> check, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (fx(check)) return;
            Thread.sleep(50);
        }
        fail("Desktop state did not arrive within " + seconds + " seconds");
    }

    private static void checkReceiptsAndReaction(UserChatService sender, UserChatService recipient,
            UUID chat, UUID message) throws Exception {
        var delivered = new CompletableFuture<Void>();
        var read = new CompletableFuture<Void>();
        var reacted = new CompletableFuture<Void>();
        sender.addListener(event -> {
            var payload = event.payload();
            if (event.eventType() == SocketEventType.RECEIPT_UPDATED
                    && message.toString().equals(payload.path("upToMessageId").asText())) {
                if ("DELIVERED".equals(payload.path("state").asText())) delivered.complete(null);
                if ("READ".equals(payload.path("state").asText())) read.complete(null);
            }
            if (event.eventType() == SocketEventType.MESSAGE_REACTED
                    && message.toString().equals(payload.path("messageId").asText())) reacted.complete(null);
        });
        // The automatic delivery event may already have arrived before the listener was registered.
        if (sender.history(chat, null).get(10, TimeUnit.SECONDS).items().getLast().state()
                != MessageDeliveryState.DELIVERED) delivered.get(10, TimeUnit.SECONDS);
        recipient.markRead(chat, message).get(10, TimeUnit.SECONDS);
        read.get(10, TimeUnit.SECONDS);
        recipient.toggleReaction(chat, message, "👍").get(10, TimeUnit.SECONDS);
        reacted.get(10, TimeUnit.SECONDS);
        var updated = sender.history(chat, null).get(10, TimeUnit.SECONDS).items().getLast();
        assertEquals(MessageDeliveryState.READ, updated.state());
        assertEquals(List.of(new MessageReactionDto("👍", 1, false)), updated.reactions());
        assertEquals(0, recipient.conversations(null).get(10, TimeUnit.SECONDS).items().stream()
                .filter(row -> row.id().equals(chat)).findFirst().orElseThrow().unreadCount());
    }

    @Test
    void twoRealClientsExchangeMessagesAndOfflineHistoryWithoutDuplicates() throws Exception {
        var config=ClientConfig.fromSystemPropertiesOrDefaults();
        try (var a=new UserChatService(config);var b=new UserChatService(config)) {
            a.login("user01","User@123").get(10,TimeUnit.SECONDS);
            b.login("user02","User@123").get(10,TimeUnit.SECONDS);
            a.connect().get(10,TimeUnit.SECONDS);b.connect().get(10,TimeUnit.SECONDS);
            UUID conversation=a.openDirect(null,"user02").get(10,TimeUnit.SECONDS);
            assertEquals(conversation,b.openDirect(null,"user01").get(10,TimeUnit.SECONDS));
            UUID id=UUID.randomUUID();
            var received=new CompletableFuture<Void>();
            b.addListener(event -> {
                if (event.eventType()==SocketEventType.MESSAGE_CREATED && event.payload().get("id").asString().equals(id.toString()))
                    received.complete(null);
            });
            var request=new SendMessageRequest(id,conversation,"realtime "+id,null,null);
            var stored=a.send(request).get(10,TimeUnit.SECONDS);
            assertEquals(id,stored.id());
            received.get(10,TimeUnit.SECONDS);
            checkReceiptsAndReaction(a, b, conversation, id);
            assertEquals(id,a.send(request).get(10,TimeUnit.SECONDS).id());
            var conflict=a.send(new SendMessageRequest(id,conversation,"different",null,null));
            var error=assertThrows(ExecutionException.class,() -> conflict.get(10,TimeUnit.SECONDS));
            assertInstanceOf(ApiClientException.class,error.getCause());
            assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT,((ApiClientException)error.getCause()).apiError().orElseThrow().code());
            b.close();
            UUID offlineId=UUID.randomUUID();
            a.send(new SendMessageRequest(offlineId,conversation,"offline "+offlineId,null,null)).get(10,TimeUnit.SECONDS);
            for (int i=0;i<51;i++) a.send(new SendMessageRequest(UUID.randomUUID(),conversation,"page "+i,null,null))
                    .get(10,TimeUnit.SECONDS);
            try (var reconnected=new UserChatService(config);var outsider=new UserChatService(config)) {
                reconnected.login("user02","User@123").get(10,TimeUnit.SECONDS);
                reconnected.connect().get(10,TimeUnit.SECONDS);
                var first=reconnected.history(conversation,null).get(10,TimeUnit.SECONDS);
                assertEquals(50,first.items().size());assertTrue(first.hasMoreOlder());
                Set<UUID> found=new HashSet<>();
                String cursor=null;
                do {
                    var page=reconnected.history(conversation,cursor).get(10,TimeUnit.SECONDS);
                    for (var message:page.items()) assertTrue(found.add(message.id()),"No duplicate across history pages");
                    cursor=page.nextCursor();
                } while(cursor!=null);
                assertTrue(found.contains(id));assertTrue(found.contains(offlineId));
                assertTrue(reconnected.conversations(null).get(10,TimeUnit.SECONDS).items().stream()
                        .anyMatch(row -> row.id().equals(conversation)));
                outsider.login("user03","User@123").get(10,TimeUnit.SECONDS);
                var denied=assertThrows(ExecutionException.class,
                        () -> outsider.history(conversation,null).get(10,TimeUnit.SECONDS));
                assertEquals(403,((ApiClientException)denied.getCause()).httpStatus());
                assertEquals(id, a.search(conversation, "realtime " + id, null).get(10, TimeUnit.SECONDS).items().getFirst().messageId());
                assertEquals(id, a.search(null, "realtime " + id, null).get(10, TimeUnit.SECONDS).items().getFirst().messageId());
                var anchor = a.aroundMessage(conversation, id).get(10, TimeUnit.SECONDS);
                assertEquals(id, anchor.anchorMessageId());
                assertTrue(anchor.hasMoreNewer());
                assertFalse(a.newerHistory(conversation, anchor.newerCursor()).get(10, TimeUnit.SECONDS).items().isEmpty());
                try (var sameUser = new UserChatService(config)) {
                    sameUser.login("user01", "User@123").get(10, TimeUnit.SECONDS);
                    sameUser.connect().get(10, TimeUnit.SECONDS);
                    var deleted = new CompletableFuture<Void>();
                    sameUser.addListener(event -> {
                        if (event.eventType() == SocketEventType.MESSAGE_DELETED_FOR_SELF) deleted.complete(null);
                    });
                    a.deleteForSelf(conversation, List.of(id)).get(10, TimeUnit.SECONDS);
                    deleted.get(10, TimeUnit.SECONDS);
                }
                assertTrue(a.search(conversation, "realtime " + id, null).get(10, TimeUnit.SECONDS).items().isEmpty());
                assertEquals(1, reconnected.search(conversation, "realtime " + id, null).get(10, TimeUnit.SECONDS).items().size());
                assertThrows(ExecutionException.class, () -> a.aroundMessage(conversation, id).get(10, TimeUnit.SECONDS));
                var extra = a.send(new SendMessageRequest(UUID.randomUUID(), conversation, "bulk delete", null, null))
                        .get(10, TimeUnit.SECONDS);
                a.deleteForSelf(conversation, List.of(offlineId, extra.id())).get(10, TimeUnit.SECONDS);
                a.deleteForSelf(conversation, List.of(offlineId, extra.id())).get(10, TimeUnit.SECONDS);
                UUID boundary = a.history(conversation, null).get(10, TimeUnit.SECONDS).items().getLast().id();
                var fresh = reconnected.send(new SendMessageRequest(UUID.randomUUID(), conversation, "after clear", null, null))
                        .get(10, TimeUnit.SECONDS);
                a.clearHistory(conversation, boundary).get(10, TimeUnit.SECONDS);
                a.clearHistory(conversation, boundary).get(10, TimeUnit.SECONDS);
                assertEquals(List.of(fresh.id()), a.history(conversation, null).get(10, TimeUnit.SECONDS).items().stream()
                        .map(MessageDto::id).toList());
                assertTrue(a.search(null, "realtime " + id, null).get(10, TimeUnit.SECONDS).items().isEmpty());
                assertEquals(50, reconnected.history(conversation, null).get(10, TimeUnit.SECONDS).items().size());
                try (var loggedInAgain = new UserChatService(config)) {
                    loggedInAgain.login("user01", "User@123").get(10, TimeUnit.SECONDS);
                    assertEquals(List.of(fresh.id()), loggedInAgain.history(conversation, null).get(10, TimeUnit.SECONDS)
                            .items().stream().map(MessageDto::id).toList());
                }
            }
        }
    }

    @Test
    void encryptedGroupSharesHistoryToNewDeviceAndRotatesWhenRemovingMember() throws Exception {
        var config = ClientConfig.fromSystemPropertiesOrDefaults();
        try (var a = new UserChatService(config); var b = new UserChatService(config)) {
            a.login("user01", "User@123").get(10, TimeUnit.SECONDS);
            b.login("user02", "User@123").get(10, TimeUnit.SECONDS);
            a.connect().get(10, TimeUnit.SECONDS); b.connect().get(10, TimeUnit.SECONDS);
            UUID userB = b.session().sessionInfo().orElseThrow().user().id();
            UUID userC = a.groupCandidates(null).get(10, TimeUnit.SECONDS).stream()
                    .filter(user -> user.username().equals("user03")).findFirst().orElseThrow().userId();
            UUID group = UUID.randomUUID();
            a.createGroup(group, "Encrypted live group", List.of(userB)).get(10, TimeUnit.SECONDS);
            var received = new CompletableFuture<Void>();
            UUID message = UUID.randomUUID();
            b.addListener(event -> {
                if (event.eventType() == SocketEventType.MESSAGE_CREATED && message.toString().equals(event.payload().path("id").asText()))
                    received.complete(null);
            });
            var stored = a.sendGroup(new SendMessageRequest(message, group, "Encrypted hello", null, null)).get(10, TimeUnit.SECONDS);
            received.get(10, TimeUnit.SECONDS);
            assertNull(stored.contentPlain()); assertNotNull(stored.contentCipher());
            var first = b.history(group, null).get(10, TimeUnit.SECONDS).items().getFirst();
            assertEquals("Encrypted hello", b.messageText(first));
            checkReceiptsAndReaction(a, b, group, message);
            assertEquals(stored.id(), a.send(new SendMessageRequest(stored.id(), group, null, stored.contentCipher(), stored.cryptoMetadata()))
                    .get(10, TimeUnit.SECONDS).id());
            b.close();
            a.addGroupMembers(group, List.of(userC)).get(10, TimeUnit.SECONDS);
            var afterAdd = a.sendGroup(new SendMessageRequest(UUID.randomUUID(), group, "After add", null, null)).get(10, TimeUnit.SECONDS);
            assertNotEquals(stored.cryptoMetadata().get("epochId"), afterAdd.cryptoMetadata().get("epochId"));
            try (var c = new UserChatService(config); var restarted = new UserChatService(config)) {
                c.login("user03", "User@123").get(10, TimeUnit.SECONDS); c.connect().get(10, TimeUnit.SECONDS);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!c.prepareGroup(group).get(10, TimeUnit.SECONDS) && System.nanoTime() < deadline) Thread.sleep(50);
                assertTrue(c.groupReady(group), "Online member shares envelopes when the new device registers");
                var history = c.history(group, null).get(10, TimeUnit.SECONDS);
                assertEquals(List.of("Encrypted hello", "After add"), history.items().stream().map(c::messageText).toList());
                restarted.login("user02", "User@123").get(10, TimeUnit.SECONDS);
                restarted.connect().get(10, TimeUnit.SECONDS);
                assertEquals(b.session().deviceId(), restarted.session().deviceId());
                assertEquals(List.of("Encrypted hello", "After add"), restarted.history(group, null).get(10, TimeUnit.SECONDS)
                        .items().stream().map(restarted::messageText).toList());
                a.removeGroupMember(group, userB).get(10, TimeUnit.SECONDS);
                var afterRemove = a.sendGroup(new SendMessageRequest(UUID.randomUUID(), group, "After remove", null, null)).get(10, TimeUnit.SECONDS);
                assertNotEquals(afterAdd.cryptoMetadata().get("epochId"), afterRemove.cryptoMetadata().get("epochId"));
                assertThrows(ExecutionException.class, () -> restarted.history(group, null).get(10, TimeUnit.SECONDS));
                assertEquals("After remove", c.messageText(c.history(group, null).get(10, TimeUnit.SECONDS).items().getLast()));
                c.deleteForSelf(group, List.of(stored.id())).get(10, TimeUnit.SECONDS);
                assertFalse(c.history(group, null).get(10, TimeUnit.SECONDS).items().stream().anyMatch(m -> m.id().equals(stored.id())));
                assertTrue(a.history(group, null).get(10, TimeUnit.SECONDS).items().stream().anyMatch(m -> m.id().equals(stored.id())));
                c.clearHistory(group, afterRemove.id()).get(10, TimeUnit.SECONDS);
                assertTrue(c.groupReady(group), "Clearing history keeps the current sending key");
                assertTrue(c.history(group, null).get(10, TimeUnit.SECONDS).items().isEmpty());
                var fresh = c.sendGroup(new SendMessageRequest(UUID.randomUUID(), group, "New after clear", null, null)).get(10, TimeUnit.SECONDS);
                assertEquals(List.of(fresh.id()), c.history(group, null).get(10, TimeUnit.SECONDS).items().stream().map(MessageDto::id).toList());
            }
        }
    }

    @Test
    void searchesAllEncryptedPagesAndMergesDirectHits() throws Exception {
        var config = ClientConfig.fromSystemPropertiesOrDefaults();
        try (var a = new UserChatService(config); var b = new UserChatService(config)) {
            a.login("user01", "User@123").get(10, TimeUnit.SECONDS); b.login("user02", "User@123").get(10, TimeUnit.SECONDS);
            a.connect().get(10, TimeUnit.SECONDS);
            UUID group = UUID.randomUUID(); UUID userB = b.session().sessionInfo().orElseThrow().user().id();
            a.createGroup(group, "Search pages", List.of(userB)).get(10, TimeUnit.SECONDS);
            String query = "Search " + UUID.randomUUID(); UUID oldest = null;
            for (int i = 0; i < 51; i++) {
                var message = a.sendGroup(new SendMessageRequest(UUID.randomUUID(), group, query + " group " + i, null, null)).get(10, TimeUnit.SECONDS);
                if (i == 0) oldest = message.id();
            }
            UUID direct = a.openDirect(userB, null).get(10, TimeUnit.SECONDS);
            a.send(new SendMessageRequest(UUID.randomUUID(), direct, query + " direct", null, null)).get(10, TimeUnit.SECONDS);
            try (var search = a.searchMessages(null, false, query, progress -> {})) {
                var first = search.page(null).get(20, TimeUnit.SECONDS);
                assertTrue(first.page().hasMore()); assertEquals(50, first.page().items().size());
                var second = search.page(first.page().nextCursor()).get(10, TimeUnit.SECONDS);
                assertFalse(second.page().hasMore()); assertEquals(2, second.page().items().size());
                UUID target = oldest;
                assertTrue(second.page().items().stream().anyMatch(hit -> hit.messageId().equals(target)));
                assertEquals(group, search.conversation(group).orElseThrow().id());
                assertEquals(target, a.aroundMessage(group, target).get(10, TimeUnit.SECONDS).anchorMessageId());
            }
            a.deleteForSelf(group, List.of(oldest)).get(10, TimeUnit.SECONDS);
            try (var search = a.searchMessages(group, true, query, progress -> {})) {
                var result = search.page(null).get(20, TimeUnit.SECONDS);
                assertEquals(50, result.page().items().size()); assertFalse(result.page().hasMore());
            }
            try (var search = b.searchMessages(group, true, query, progress -> {})) {
                assertTrue(search.page(null).get(20, TimeUnit.SECONDS).page().hasMore(), "Self deletion does not hide another member's results");
            }
            var cancelled = a.searchMessages(group, true, query, progress -> {}); cancelled.close();
            assertThrows(CancellationException.class, () -> cancelled.page(null).join());
            a.close(); b.close();
            try (var newDevice = new UserChatService(config, keys.resolve("new-device"))) {
                newDevice.login("user02", "User@123").get(10, TimeUnit.SECONDS);
                try (var search = newDevice.searchMessages(group, true, query, progress -> {})) {
                    var result = search.page(null).get(10, TimeUnit.SECONDS);
                    assertEquals(1, result.unavailableGroups()); assertTrue(result.page().items().isEmpty());
                }
            }
        }
    }

    @Test
    void twoClientsManageGroupMetadataAndEnforceRoles() throws Exception {
        var config = ClientConfig.fromSystemPropertiesOrDefaults();
        try (var a = new UserChatService(config); var b = new UserChatService(config); var c = new UserChatService(config)) {
            a.login("user01","User@123").get(10,TimeUnit.SECONDS);
            b.login("user02","User@123").get(10,TimeUnit.SECONDS);
            c.login("user03","User@123").get(10,TimeUnit.SECONDS);
            a.connect().get(10,TimeUnit.SECONDS);
            b.connect().get(10,TimeUnit.SECONDS);
            UUID userB = b.session().sessionInfo().orElseThrow().user().id();
            UUID userC = c.session().sessionInfo().orElseThrow().user().id();
            UUID id = UUID.randomUUID();
            var created = a.createGroup(id,"Live group",List.of(userB)).get(10,TimeUnit.SECONDS);
            assertEquals(2, created.members().size());
            assertEquals(id, a.createGroup(id,"Live group",List.of(userB)).get(10,TimeUnit.SECONDS).id());
            assertTrue(b.conversations(null).get(10,TimeUnit.SECONDS).items().stream()
                    .anyMatch(row -> row.id().equals(id) && row.type() == ConversationType.GROUP && row.memberCount() == 2));
            var denied = assertThrows(ExecutionException.class, () -> b.renameGroup(id,"Denied").get(10,TimeUnit.SECONDS));
            assertEquals(403, ((ApiClientException) denied.getCause()).httpStatus());
            var renamed = new CompletableFuture<Void>();
            b.addListener(event -> {
                if (event.eventType() == SocketEventType.GROUP_RENAMED
                        && event.payload().get("conversationId").asString().equals(id.toString())) renamed.complete(null);
            });
            a.renameGroup(id,"Live renamed").get(10,TimeUnit.SECONDS);
            renamed.get(10,TimeUnit.SECONDS);
            assertEquals("Live renamed", b.groupDetail(id).get(10,TimeUnit.SECONDS).name());
            assertEquals(3, a.addGroupMembers(id,List.of(userC)).get(10,TimeUnit.SECONDS).members().size());
            a.grantGroupAdmin(id,userB).get(10,TimeUnit.SECONDS);
            assertTrue(b.groupDetail(id).get(10,TimeUnit.SECONDS).members().stream()
                    .anyMatch(member -> member.userId().equals(userB) && member.role() == GroupMemberRole.ADMIN));
            b.removeGroupMember(id,userC).get(10,TimeUnit.SECONDS);
            assertThrows(ExecutionException.class, () -> c.groupDetail(id).get(10,TimeUnit.SECONDS));
            assertFalse(c.conversations(null).get(10,TimeUnit.SECONDS).items().stream().anyMatch(row -> row.id().equals(id)));
            try (var reopened = new UserChatService(config)) {
                reopened.login("user02","User@123").get(10,TimeUnit.SECONDS);
                assertEquals(2, reopened.groupDetail(id).get(10,TimeUnit.SECONDS).members().size());
            }
        }
    }

}
