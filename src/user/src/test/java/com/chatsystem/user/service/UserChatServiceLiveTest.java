package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.messaging.*;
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
    @Test
    @EnabledIfSystemProperty(named="chatsystem.uiTests", matches="true")
    void loginAndSendFromDesktopScreen() throws Exception {
        var ready = new CountDownLatch(1);
        javafx.application.Platform.startup(() -> {
            javafx.application.Platform.setImplicitExit(false);
            ready.countDown();
        });
        assertTrue(ready.await(10, TimeUnit.SECONDS));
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
                    .anyMatch(node -> node.lookupAll(".label").stream().anyMatch(label ->
                            label instanceof javafx.scene.control.Label value && value.getText().contains("Đã lưu"))));
            screenshot(stage, "direct");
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
        String directory = System.getProperty("chatsystem.uiScreenshotDir");
        if (directory == null) return;
        fx(() -> {
            var snapshot = stage.getScene().snapshot(null);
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

    private static <T> T fx(Callable<T> callable) throws Exception {
        var task = new FutureTask<>(callable);
        javafx.application.Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void awaitFx(Callable<Boolean> check) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (fx(check)) return;
            Thread.sleep(50);
        }
        fail("Desktop state did not arrive within 10 seconds");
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
            }
        }
    }
}
