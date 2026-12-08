package com.chatsystem.user.controller.profile;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserAuthService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Actual FXML/JavaFX and HTTP client against a local fixture, not PostgreSQL acceptance. */
@EnabledIfSystemProperty(named = "chatsystem.uiTests", matches = "true")
class ProfileLiveUiIT {
    private static final String PROFILE = """
            {"username":"alice01","email":"alice@example.test","fullName":"Alice Original","address":"Town",\
            "dateOfBirth":"2000-02-29","gender":"FEMALE"}
            """;

    @BeforeAll
    static void startJavaFx() throws Exception {
        var ready = new CountDownLatch(1);
        Platform.startup(() -> { Platform.setImplicitExit(false); ready.countDown(); });
        assertTrue(ready.await(10, TimeUnit.SECONDS));
    }

    @AfterAll static void stopJavaFx() { Platform.exit(); }

    @Test
    void disablesSaveDuringInitialLoadAndPendingSaveThenShowsServerResult() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            assertTrue(server.loadStarted.await(5, TimeUnit.SECONDS));
            fx(() -> {
                assertTrue(view.save().isDisabled(), "Save must be disabled until initial profile is loaded");
                assertEquals("", view.text("#fullName").getText());
                assertTrue(view.root.lookup("#changeEmailButton").isVisible());
                assertTrue(view.root.lookup("#changeEmailButton").isDisabled());
                return null;
            });
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> {
                view.text("#fullName").setText("Alice Updated");
                view.save().fire();
                return null;
            });
            assertTrue(server.saveStarted.await(5, TimeUnit.SECONDS));
            fx(() -> {
                assertTrue(view.save().isDisabled(), "Save must be disabled while PATCH is pending");
                view.save().fire();
                return null;
            });
            assertEquals(1, server.patchCount.get());
            server.saveRelease.countDown();
            await(() -> view.notice().getText().contains("Đã lưu"));
            fx(() -> { assertFalse(view.save().isDisabled()); return null; });
        }
    }

    @Test
    void clearsEveryOldProfileFieldOnReentryAndDoesNotSaveAfterLoadFailure() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            server.status.set(503);
            fx(() -> {
                view.controller.onLeave();
                view.controller.onEnter(view.navigator, UserViews.PROFILE);
                assertEquals("", view.text("#address").getText(), "Old address must not survive reload");
                assertNull(((DatePicker) view.root.lookup("#birthDate")).getValue(), "Old birthday must not survive reload");
                assertFalse(((RadioButton) view.root.lookup("#genderFemale")).isSelected());
                return null;
            });
            await(() -> !view.notice().getText().isEmpty() && !view.notice().getText().contains("Đang tải"));
            fx(() -> {
                assertTrue(view.save().isDisabled(), "Load failure must not enable saving stale data");
                assertFalse(view.notice().getText().contains("Đã lưu"));
                return null;
            });
            assertEquals(0, server.patchCount.get());
            server.status.set(200);
            fx(() -> {
                var retry = (Button) view.root.lookup("#profileRetry");
                assertTrue(retry.isVisible());
                retry.fire();
                return null;
            });
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> { assertFalse(view.save().isDisabled()); return null; });
        }
    }

    @Test
    void ignoresResponseFromAnEarlierSession() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            assertTrue(server.loadStarted.await(5, TimeUnit.SECONDS));
            fx(() -> { authenticate(view.service, "second-session"); return null; });
            server.loadRelease.countDown();
            assertTrue(server.responded.await(5, TimeUnit.SECONDS));
            Thread.sleep(250);
            fx(() -> {
                assertEquals("", view.text("#fullName").getText(), "Old session result must not become the new account profile");
                assertEquals("", view.text("#email").getText());
                return null;
            });
        }
    }

    @Test
    void showsSaveFailureWithoutClaimingSuccessAndPreservesDraft() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            server.status.set(503);
            fx(() -> { view.text("#fullName").setText("Unsaved draft"); view.save().fire(); return null; });
            assertTrue(server.saveStarted.await(5, TimeUnit.SECONDS));
            server.saveRelease.countDown();
            await(() -> !view.notice().getText().isEmpty() && !view.notice().getText().contains("Đang tải"));
            fx(() -> {
                assertEquals("Unsaved draft", view.text("#fullName").getText());
                assertFalse(view.notice().getText().contains("Đã lưu"));
                assertFalse(view.save().isDisabled(), "Transient save error must allow retry");
                return null;
            });
        }
    }

    @Test
    void invalidTypedBirthdayCannotSilentlyClearTheStoredBirthday() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> {
                var birthday = (DatePicker) view.root.lookup("#birthDate");
                birthday.getEditor().requestFocus();
                birthday.getEditor().setText("31/02/2000");
                view.text("#address").requestFocus();
                view.save().fire();
                return null;
            });
            fx(() -> {
                assertEquals("Ngày sinh không hợp lệ", ((Label) view.root.lookup("#dateError")).getText());
                assertEquals("31/02/2000", ((DatePicker) view.root.lookup("#birthDate")).getEditor().getText());
                return null;
            });
            assertEquals(0, server.patchCount.get(), "Invalid date must not be silently PATCHed as null");
        }
    }

    @Test
    void invalidBirthdayClearedBackToEmptyDoesNotSaveUnchangedProfile() throws Exception {
        try (var server = new Fixture()) {
            server.saved.set(PROFILE.replace("\"2000-02-29\"", "null").replace("\"Town\"", "null"));
            try (var view = open(server)) {
                server.loadRelease.countDown();
                await(() -> view.text("#fullName").getText().equals("Alice Original"));
                fx(() -> {
                    var birthday = (DatePicker) view.root.lookup("#birthDate");
                    birthday.getEditor().requestFocus();
                    birthday.getEditor().setText("31/02/2000");
                    view.text("#address").requestFocus();
                    view.save().fire();
                    assertEquals("Ngày sinh không hợp lệ", ((Label) view.root.lookup("#dateError")).getText());
                    birthday.getEditor().requestFocus();
                    birthday.getEditor().selectAll();
                    birthday.getEditor().replaceSelection("");
                    view.text("#address").requestFocus();
                    view.save().fire();
                    assertEquals("", ((Label) view.root.lookup("#dateError")).getText());
                    assertEquals("Chưa có thay đổi để lưu", view.notice().getText());
                    return null;
                });
                assertEquals(0, server.patchCount.get(), "Returning to the original empty birthday must not send PATCH");
            }
        }
    }

    @Test
    void futureBirthdayShowsConciseValidationError() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> {
                var birthday = (DatePicker) view.root.lookup("#birthDate");
                birthday.setValue(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(1));
                view.save().fire();
                assertEquals("Ngày sinh không hợp lệ", ((Label) view.root.lookup("#dateError")).getText());
                return null;
            });
            assertEquals(0, server.patchCount.get());
        }
    }

    @Test
    void clearingStoredBirthdaySavesOnceAndRepeatedSaveIsUnchanged() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            server.saveRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> {
                var birthday = (DatePicker) view.root.lookup("#birthDate");
                birthday.getEditor().requestFocus();
                birthday.getEditor().selectAll();
                birthday.getEditor().replaceSelection("");
                view.text("#address").requestFocus();
                view.save().fire();
                return null;
            });
            await(() -> view.notice().getText().contains("Đã lưu"));
            assertEquals(1, server.patchCount.get(), "Clearing a stored birthday is a real edit");
            fx(() -> {
                assertNull(((DatePicker) view.root.lookup("#birthDate")).getValue());
                view.text("#fullName").setText("  Alice Original  ");
                view.text("#address").setText("  Town  ");
                view.save().fire();
                assertEquals("Chưa có thay đổi để lưu", view.notice().getText());
                return null;
            });
            assertEquals(1, server.patchCount.get(), "Saved fields and whitespace-only edits must not send another PATCH");
        }
    }

    @Test
    void passwordChangeUsesInlineCurrentPasswordErrorAndKeepsCurrentSession() throws Exception {
        try (var server = new Fixture(); var view = open(server)) {
            server.loadRelease.countDown();
            await(() -> view.text("#fullName").getText().equals("Alice Original"));
            fx(() -> {
                view.text("#currentPassword").setText("Current@123");
                view.text("#newPassword").setText("weak");
                view.text("#confirmPassword").setText("weak");
                ((Button) view.root.lookup("#passwordSave")).fire();
                assertFalse(((Label) view.root.lookup("#newPasswordError")).getText().isEmpty());
                assertEquals(0, server.passwordCount.get());
                view.text("#currentPassword").setText("Wrong@123");
                view.text("#newPassword").setText("Changed@123");
                view.text("#confirmPassword").setText("Changed@123");
                ((Button) view.root.lookup("#passwordSave")).fire();
                for (String id : java.util.List.of("#currentPassword", "#newPassword", "#confirmPassword", "#showCurrentPassword", "#showNewPassword", "#showConfirmPassword", "#passwordSave")) {
                    assertTrue(view.root.lookup(id).isDisabled(), id);
                }
                ((Button) view.root.lookup("#passwordSave")).fire();
                return null;
            });
            await(() -> ((Label) view.root.lookup("#currentPasswordError")).getText().contains("không đúng"));
            assertEquals(1, server.passwordCount.get());
            assertTrue(view.service.sessionStore().isAuthenticated());
            fx(() -> { view.text("#currentPassword").setText("Current@123"); ((Button) view.root.lookup("#passwordSave")).fire(); return null; });
            await(() -> ((Label) view.root.lookup("#passwordNotice")).getText().equals("Đã đổi mật khẩu"));
            fx(() -> {
                for (String id : java.util.List.of("#currentPassword", "#newPassword", "#confirmPassword")) assertEquals("", view.text(id).getText());
                return null;
            });
            assertEquals(2, server.passwordCount.get());
            assertTrue(view.service.sessionStore().isAuthenticated());
        }
    }

    private static View open(Fixture fixture) throws Exception {
        return fx(() -> {
            var service = new UserAuthService(new ClientConfig(
                    URI.create("http://127.0.0.1:" + fixture.server.getAddress().getPort()),
                    java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
            authenticate(service, "first-session");
            var navigator = UserApplication.createNavigator(service);
            var loader = new FXMLLoader(UserApplication.class.getResource("/com/chatsystem/user/fxml/profile/profile.fxml"));
            Parent root = loader.load();
            navigator.themes().apply(root);
            var controller = (ProfileController) loader.getController();
            var stage = new Stage();
            stage.setScene(new Scene(root, 660, 500));
            stage.show();
            controller.onEnter(navigator, UserViews.PROFILE);
            return new View(stage, root, controller, navigator, service);
        });
    }

    private static void authenticate(UserAuthService service, String token) {
        service.sessionStore().updateSession(token, new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT,
                Instant.now(), new AuthenticatedUserSummary(UUID.randomUUID(), "alice01", "Alice", "alice@example.test",
                UserRole.USER, AccountStatus.ACTIVE, true)));
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (fx(condition::getAsBoolean)) return;
            Thread.sleep(25);
        }
        fail("Timed out waiting for the profile UI");
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }

    private record View(Stage stage, Parent root, ProfileController controller, ViewNavigator navigator,
                        UserAuthService service) implements AutoCloseable {
        TextField text(String selector) { return (TextField) root.lookup(selector); }
        Button save() { return (Button) root.lookup("#profileSave"); }
        Label notice() { return (Label) root.lookup("#profileNotice"); }
        @Override public void close() throws Exception {
            fx(() -> { controller.onLeave(); navigator.close(); stage.close(); return null; });
        }
    }

    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        final CountDownLatch loadStarted = new CountDownLatch(1);
        final CountDownLatch loadRelease = new CountDownLatch(1);
        final CountDownLatch saveStarted = new CountDownLatch(1);
        final CountDownLatch saveRelease = new CountDownLatch(1);
        final CountDownLatch responded = new CountDownLatch(1);
        final AtomicInteger status = new AtomicInteger(200);
        final AtomicInteger patchCount = new AtomicInteger();
        final AtomicInteger passwordCount = new AtomicInteger();
        final AtomicReference<String> saved = new AtomicReference<>(PROFILE);

        Fixture() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/api/v1/profile", this::handle);
            server.createContext("/api/v1/profile/password", exchange -> {
                passwordCount.incrementAndGet();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (body.contains("Wrong@123")) {
                    byte[] error = ("{\"code\":\"VALIDATION_ERROR\",\"status\":400,\"message\":\"Mật khẩu hiện tại không đúng.\",\"timestamp\":\"2026-12-08T00:00:00Z\",\"path\":\"/profile/password\",\"requestId\":\"test\",\"retryable\":false,\"details\":[{\"field\":\"currentPassword\",\"code\":\"INVALID_PASSWORD\",\"message\":\"Mật khẩu hiện tại không đúng.\"}]}").getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(400, error.length); exchange.getResponseBody().write(error);
                } else { exchange.sendResponseHeaders(204, -1); }
                exchange.close();
            });
            server.start();
        }

        private void handle(HttpExchange exchange) {
            try (exchange) {
                boolean patch = exchange.getRequestMethod().equals("PATCH");
                String body = patch ? new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8) : saved.get();
                (patch ? saveStarted : loadStarted).countDown();
                if (patch) patchCount.incrementAndGet();
                assertTrue((patch ? saveRelease : loadRelease).await(8, TimeUnit.SECONDS));
                int code = status.get();
                if (patch && code == 200) {
                    body = body.strip().replaceFirst("^\\{", "{\"username\":\"alice01\",\"email\":\"alice@example.test\",");
                    saved.set(body);
                }
                if (code != 200) body = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"Profile service unavailable\",\"retryable\":true,\"details\":[]}";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, bytes.length);
                exchange.getResponseBody().write(bytes);
                responded.countDown();
            } catch (Exception ex) {
                // A canceled request may close its socket before the fixture replies.
                responded.countDown();
            }
        }

        @Override public void close() {
            loadRelease.countDown();
            saveRelease.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
