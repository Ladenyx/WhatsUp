package com.chatsystem.user.controller.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.LoginRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.theme.ThemeManager.Mode;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.service.UserAuthService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.json.JsonMapper;

// Run explicitly in a separate JVM from UserApplicationTest; JavaFX cannot be restarted.
@EnabledIfSystemProperty(named = "chatsystem.uiTests", matches = "true")
class AuthPreviewUiIT {
    private static final ConcurrentLinkedQueue<Throwable> FX_ERRORS = new ConcurrentLinkedQueue<>();
    private static final List<Preview> PREVIEWS = List.of(
            new Preview(1280, 720, Mode.LIGHT, ""),
            new Preview(1280, 720, Mode.DARK, "-dark"),
            new Preview(1024, 640, Mode.LIGHT, "-small"),
            new Preview(1024, 640, Mode.DARK, "-small-dark"));

    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        Platform.startup(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> FX_ERRORS.add(error));
            Platform.setImplicitExit(false);
            ready.countDown();
        });
        assertTrue(ready.await(10, TimeUnit.SECONDS));
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @AfterEach
    void noUnhandledJavaFxErrors() {
        var errors = List.copyOf(FX_ERRORS);
        FX_ERRORS.clear();
        assertTrue(errors.isEmpty(), () -> "Unhandled JavaFX errors: " + errors);
    }

    @Test
    void signInShowsInlineErrorsAndFocusesFirstMissingField() throws Exception {
        withAuthWindow(PREVIEWS.getFirst(), (stage, navigator) -> {
            var root = navigator.getRoot();
            click(root, "authSignInSubmit");
            assertEquals("Vui lòng nhập tên đăng nhập.", labelText(root, "authSignInUsernameError"));
            assertEquals("Vui lòng nhập mật khẩu.", labelText(root, "authSignInPasswordError"));
            assertSame(authField(root, "authSignInUsername"), stage.getScene().getFocusOwner());
            authField(root, "authSignInUsername").setText("demo_user");
            assertFalse(requireNode(root, "authSignInUsernameError").isVisible());
        });
    }

    @Test
    void otpTypingBackspaceAndPasteKeepOneAsciiDigitPerBox() throws Exception {
        withAuthWindow(PREVIEWS.getFirst(), (stage, navigator) -> {
            var now = Instant.now();
            navigator.reset(UserViews.VERIFY_EMAIL, new UserViewInputs.RegistrationVerification(
                    new RegistrationChallengeResponse(UUID.randomUUID(), "d***@example.test", now.plusSeconds(1800), now.plusSeconds(600), now.plusSeconds(60)),
                    ignored -> {}, () -> {}, () -> {}));
            var root = navigator.getRoot();
            authField(root, "authVerifyDigit1").requestFocus();
            for (int index = 1; index <= 6; index++) {
                var field = authField(root, "authVerifyDigit" + index);
                field.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_TYPED, String.valueOf(index), "", javafx.scene.input.KeyCode.UNDEFINED, false, false, false, false));
                assertEquals(String.valueOf(index), field.getText());
                if (index < 6) {
                    assertEquals("Nhập đủ 6 chữ số", labelText(root, "feedback"));
                    assertSame(authField(root, "authVerifyDigit" + (index + 1)), stage.getScene().getFocusOwner());
                }
            }
            assertFalse(requireNode(root, "feedback").isVisible());
            var sixth = authField(root, "authVerifyDigit6");
            sixth.clear();
            sixth.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.BACK_SPACE, false, false, false, false));
            assertEquals("", authField(root, "authVerifyDigit5").getText());
            assertSame(authField(root, "authVerifyDigit5"), stage.getScene().getFocusOwner());
            var clipboard = new javafx.scene.input.ClipboardContent();
            clipboard.putString("012345");
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(clipboard);
            authField(root, "authVerifyDigit1").selectAll();
            ((javafx.scene.control.TextField) authField(root, "authVerifyDigit1")).paste();
            for (int index = 1; index <= 6; index++) {
                assertEquals(String.valueOf(index - 1), authField(root, "authVerifyDigit" + index).getText());
            }
            digitsClear(root);
            authField(root, "authVerifyDigit1").setText("1");
            authField(root, "authVerifyDigit1").setText("123456");
            assertFalse(requireNode(root, "authVerifySubmit").isDisabled());
            assertFalse(requireNode(root, "feedback").isVisible());
            authField(root, "authVerifyDigit1").setText("0");
            authField(root, "authVerifyDigit1").setText("１２");
            assertEquals("0", authField(root, "authVerifyDigit1").getText());
        });
    }

    @Test
    void startsOnOfflineSignInAndShowsRailInWorkspaceIncludingE2ee() throws Exception {
        for (var preview : PREVIEWS) {
            withAuthWindow(preview, (stage, navigator) -> {
                var root = navigator.getRoot();
                assertAuthRoute(navigator, UserViews.SIGN_IN);
                var submit = assertInstanceOf(Button.class, shownNode(root, "authSignInSubmit"));
                assertReadableSubmit(submit, preview);
                captureAuth(stage, preview.signInImage());

                var toggle = assertInstanceOf(Button.class, shownNode(root, "authSignInShowPassword"));
                var masked = assertInstanceOf(PasswordField.class, shownNode(root, "authSignInPassword"));
                var plain = assertInstanceOf(TextInputControl.class, requireNode(root, "authSignInPasswordVisible"));
                var closedEye = toggle.getGraphic();
                assertEquals("Hiện mật khẩu", toggle.getAccessibleText());
                assertFalse(plain.isVisible());
                masked.setText("sample-only");

                toggle.fire();
                assertEquals("Ẩn mật khẩu", toggle.getAccessibleText());
                assertNotSame(closedEye, toggle.getGraphic());
                assertTrue(plain.isVisible());
                assertFalse(masked.isVisible());
                assertEquals("sample-only", plain.getText());

                toggle.fire();
                assertSame(closedEye, toggle.getGraphic());
                assertFalse(plain.isVisible());
                assertTrue(masked.isVisible());
                masked.clear();
                assertEquals("", authField(root, "authSignInUsername").getText());
                assertEquals("", masked.getText());

                authField(root, "authSignInUsername").setText("demo_user");
                authField(root, "authSignInPassword").setText("Preview@123");
                click(root, "authSignInSubmit");
                assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
                assertRail(root, true);
                assertNotNull(requireNode(root, "workspaceSettings"));

                navigator.navigate(UserViews.E2EE_KEY_SETUP, UserViewInputs.E2eeKeySetup.RECOVER);
                assertEquals(UserViews.E2EE_KEY_SETUP, navigator.currentViewProperty().get());
                assertInstanceOf(javafx.scene.control.PasswordField.class, requireNode(root, "recoveryCode"));
                assertTrue(requireNode(root, "keySubmit").isDisabled());
                assertRail(root, true);
                assertTrue(navigator.goBack());
                assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
                assertRail(root, true);

                click(root, "signOut");
                assertAuthRoute(navigator, UserViews.SIGN_IN);
            });
        }
    }

    @Test
    void signUpPreviewRequiresOtpAndKeepsInvalidBirthDateForCorrection() throws Exception {
        for (var preview : PREVIEWS) {
            withAuthWindow(preview, (stage, navigator) -> {
                var root = navigator.getRoot();
                click(root, "authOpenSignUp");
                assertAuthRoute(navigator, UserViews.SIGN_UP);
                captureAuth(stage, "U-SCR-02-sign-up-username" + preview.suffix());
                authField(root, "authSignUpUsername").setText("demo_user");
                click(root, "authSignUpContinue");
                assertPasswordRulesShown(root);
                captureAuth(stage, "U-SCR-02-sign-up-password" + preview.suffix());
                authField(root, "authSignUpPassword").setText("Preview@123");
                for (String rule : List.of("ruleLength", "ruleUpper", "ruleLower", "ruleDigit", "ruleSymbol")) {
                    assertTrue(requireNode(root, rule).getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("met")));
                }
                authField(root, "authSignUpPasswordConfirm").setText("Preview@123");
                click(root, "authSignUpContinue");
                authField(root, "authSignUpEmail").setText("preview@example.test");
                captureAuth(stage, "U-SCR-02-sign-up-email" + preview.suffix());
                click(root, "authSignUpContinue");
                assertAuthRoute(navigator, UserViews.VERIFY_EMAIL);
                for (int digit = 1; digit <= 6; digit++) {
                    authField(root, "authVerifyDigit" + digit).setText("1");
                }
                click(root, "authVerifySubmit");
                assertAuthRoute(navigator, UserViews.SIGN_UP);
                authField(root, "authSignUpFullName").setText("Nguyễn Văn An");
                authField(root, "authSignUpBirthDate").setText("31/02/2000");
                authField(root, "authSignUpFullName").requestFocus();
                assertEquals("31/02/2000", authField(root, "authSignUpBirthDate").getText());
                click(root, "authSignUpContinue");
                assertAuthRoute(navigator, UserViews.SIGN_UP);
                assertEquals("Ngày sinh không hợp lệ.", labelText(root, "authSignUpBirthDateError"));
                authField(root, "authSignUpBirthDate").setText("29/02/2000");
                assertFalse(requireNode(root, "authSignUpBirthDateError").isVisible());
                captureAuth(stage, "U-SCR-02-sign-up-profile" + preview.suffix());
                click(root, "authSignUpContinue");
                assertAuthRoute(navigator, UserViews.SIGN_IN);
            });
        }
    }

    @Test
    void liveSignInHandlesRejectedCredentialsAndRailLogoutSendsTheBearer() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var jackson = JsonMapper.builder().build();
        var requests = new ConcurrentLinkedQueue<LoginRequest>();
        var logoutBearer = new CompletableFuture<String>();
        var now = Instant.parse("2026-11-30T00:00:00Z");
        var session = new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT, now,
                new AuthenticatedUserSummary(UUID.randomUUID(), "demo_user", "Demo User",
                        "demo@example.test", UserRole.USER, AccountStatus.ACTIVE, true));
        server.createContext("/api/v1/auth/login", exchange -> {
            LoginRequest login = jackson.readValue(exchange.getRequestBody(), LoginRequest.class);
            requests.add(login);
            if ("right-test-password".equals(login.password())) {
                respond(exchange, 200, jackson.writeValueAsBytes(LoginResponse.sessionGranted("test-only", session)));
            } else {
                respond(exchange, 401, jackson.writeValueAsBytes(ApiError.of(ErrorCode.UNAUTHORIZED,
                        "Thông tin đăng nhập không đúng.", now, "/api/v1/auth/login", "test-only")));
            }
        });
        server.createContext("/api/v1/auth/logout", exchange -> {
            logoutBearer.complete(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        var config = new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                java.time.Duration.ofSeconds(3), java.time.Duration.ofSeconds(5), null, null);
        var auth = new UserAuthService(config);
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                authField(root, "authSignInUsername").setText("demo_user");
                authField(root, "authSignInPassword").setText("wrong-test-password");
                click(root, "authSignInSubmit");
                awaitFx(() -> requireNode(root, "authSignInFeedback").isVisible());
                assertAuthRoute(navigator, UserViews.SIGN_IN);
                assertFalse(auth.sessionStore().isAuthenticated());
                assertEquals("Tên đăng nhập hoặc mật khẩu không đúng.", labelText(root, "authSignInFeedback"));
                assertEquals("", authField(root, "authSignInPassword").getText());

                authField(root, "authSignInPassword").setText("right-test-password");
                click(root, "authSignInSubmit");
                awaitFx(() -> UserViews.CONVERSATIONS.equals(navigator.currentViewProperty().get()));
                assertEquals(session, auth.sessionStore().sessionInfo().orElseThrow());
                click(root, "signOut");
                assertAuthRoute(navigator, UserViews.SIGN_IN);
                assertFalse(auth.sessionStore().isAuthenticated());
            });
            assertEquals("Bearer test-only", logoutBearer.get(5, TimeUnit.SECONDS));
            assertEquals(2, requests.size());
            for (LoginRequest request : requests) {
                assertEquals(SessionScope.USER_CLIENT, request.scope());
                assertEquals(auth.sessionStore().launchId(), request.launchId());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void passwordRecoveryPreviewShowsEachScreenWithoutResettingAPassword() throws Exception {
        for (var preview : PREVIEWS) {
            withAuthWindow(preview, (stage, navigator) -> {
                var root = navigator.getRoot();
                click(root, "authOpenForgotPassword");
                assertAuthRoute(navigator, UserViews.FORGOT_PASSWORD);
                captureAuth(stage, "U-SCR-04-forgot-username" + preview.suffix());
                authField(root, "authForgotUsername").setText("demo_user");
                click(root, "authForgotContinue");
                shownNode(root, "authForgotEmail");
                captureAuth(stage, "U-SCR-04-forgot-email" + preview.suffix());
                authField(root, "authForgotEmail").setText("demo@example.test");
                click(root, "authForgotContinue");
                shownNode(root, "checkEmailStep");
                assertPreviewResendDisabled(root, "authForgotResend");
                captureAuth(stage, "U-SCR-04-check-email" + preview.suffix());
                click(root, "authForgotContinue");
                assertAuthRoute(navigator, UserViews.FORCE_CHANGE_PASSWORD);
                captureAuth(stage, "U-SCR-05-temporary-password" + preview.suffix());
                authField(root, "authTemporaryPassword").setText("Temporary@123");
                click(root, "authForceContinue");
                shownNode(root, "authNewPassword");
                assertPasswordRulesShown(root);
                captureAuth(stage, "U-SCR-05-new-password" + preview.suffix());
                authField(root, "authNewPassword").setText("Preview@123");
                authField(root, "authConfirmNewPassword").setText("Preview@123");
                click(root, "authForceContinue");
                assertAuthRoute(navigator, UserViews.SIGN_IN);
            });
        }
    }

    @Test
    void sevenCharacterPasswordIsBlockedOnClientEvenWhenBothFieldsAreRevealed() throws Exception {
        withAuthWindow(PREVIEWS.getFirst(), (stage, navigator) -> {
            var root = navigator.getRoot();
            click(root, "authOpenSignUp");
            authField(root, "authSignUpUsername").setText("demo_user");
            click(root, "authSignUpContinue");
            click(root, "showPassword");
            click(root, "showConfirmation");
            authField(root, "visiblePassword").setText("User@12");
            authField(root, "visibleConfirmation").setText("User@12");
            click(root, "authSignUpContinue");
            assertTrue(requireNode(root, "passwordStep").isVisible());
            assertFalse(requireNode(root, "emailStep").isVisible());
            assertTrue(requireNode(root, "authSignUpPasswordError").isVisible());
            assertTrue(labelText(root, "authSignUpPasswordError").contains("8–128"));
            assertTrue(labelText(root, "ruleLength").startsWith("○"));
            assertTrue(labelText(root, "ruleUpper").startsWith("✓"));
            assertFalse(requireNode(root, "ruleLength").getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("met")));
            authField(root, "visiblePassword").setText("User@123");
            authField(root, "visibleConfirmation").setText("User@123");
            click(root, "authSignUpContinue");
            assertTrue(requireNode(root, "emailStep").isVisible());
        });
    }

    @Test
    void liveRegistrationSendsCredentialsThenOtpThenOnlyVerifiedProfile() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        UUID id = UUID.randomUUID();
        var now = Instant.now();
        var completed = new CompletableFuture<CompleteRegistrationRequest>();
        var requests = new ConcurrentLinkedQueue<String>();
        var challenge = new RegistrationChallengeResponse(id, "d***@example.test", now.plusSeconds(1800), now.plusSeconds(570), now.plusSeconds(30));
        server.createContext("/api/v1/auth/registrations", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path);
            if (path.endsWith("/username-availability")) {
                respond(exchange, 200, json.writeValueAsBytes(new UsernameAvailabilityResponse(true)));
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1); exchange.close();
            } else if (path.endsWith("/email")) {
                assertEquals("PATCH", exchange.getRequestMethod());
                assertEquals("changed@example.test", json.readValue(exchange.getRequestBody(), ChangeRegistrationEmailRequest.class).email());
                respond(exchange, 200, json.writeValueAsBytes(new RegistrationChallengeResponse(id, "c***@example.test", challenge.registrationExpiresAt(),
                        now.plusSeconds(600), Instant.now().minusSeconds(1))));
            } else if (path.endsWith("/resend-code")) {
                respond(exchange, 200, json.writeValueAsBytes(new RegistrationChallengeResponse(id, "c***@example.test", challenge.registrationExpiresAt(),
                        now.plusSeconds(600), Instant.now().plusSeconds(60))));
            } else if (path.endsWith("/verify")) {
                var code = json.readValue(exchange.getRequestBody(), VerifyEmailCodeRequest.class);
                if (!code.code().equals("123456")) { respond(exchange, 400, json.writeValueAsBytes(ApiError.of(ErrorCode.VALIDATION_ERROR, "Mã sai", now, path, "test"))); return; }
                respond(exchange, 200, json.writeValueAsBytes(new VerifyRegistrationResponse(id, "completion-only", challenge.registrationExpiresAt())));
            } else if (path.endsWith("/complete")) {
                completed.complete(json.readValue(exchange.getRequestBody(), CompleteRegistrationRequest.class));
                respond(exchange, 201, json.writeValueAsBytes(new AuthenticatedUserSummary(UUID.randomUUID(), "demo_user", "Test User",
                        "demo@example.test", UserRole.USER, AccountStatus.ACTIVE, true)));
            } else {
                var create = json.readValue(exchange.getRequestBody(), CreateRegistrationRequest.class);
                assertEquals("demo_user", create.username());
                respond(exchange, 201, json.writeValueAsBytes(challenge));
            }
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                java.time.Duration.ofSeconds(3), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                click(root, "authOpenSignUp");
                authField(root, "authSignUpUsername").setText("demo_user"); click(root, "authSignUpContinue");
                awaitFx(() -> requireNode(root, "passwordStep").isVisible());
                authField(root, "authSignUpPassword").setText("Signup@123");
                authField(root, "authSignUpPasswordConfirm").setText("Signup@123"); click(root, "authSignUpContinue");
                authField(root, "authSignUpEmail").setText("demo@example.test"); click(root, "authSignUpContinue");
                awaitFx(() -> UserViews.VERIFY_EMAIL.equals(navigator.currentViewProperty().get()));
                assertFalse(auth.sessionStore().isAuthenticated());
                assertFalse(completed.isDone());
                click(root, "authVerifyChangeEmail");
                assertTrue(requireNode(root, "emailWait").isVisible());
                authField(root, "authSignUpEmail").setText("changed@example.test");
                assertFalse(requireNode(root, "emailWait").isVisible());
                click(root, "authSignUpContinue");
                awaitFx(() -> UserViews.VERIFY_EMAIL.equals(navigator.currentViewProperty().get()));
                assertEquals("c***@example.test", labelText(root, "maskedEmail"));
                click(root, "authVerifyResend");
                awaitFx(() -> ((Button) requireNode(root, "authVerifyResend")).getText().startsWith("Gửi lại mã ("));
                authField(root, "authVerifyDigit1").setText("123456");
                click(root, "authVerifySubmit");
                awaitFx(() -> UserViews.SIGN_UP.equals(navigator.currentViewProperty().get()));
                assertFalse(navigator.goBack(), "Alt + Left cannot re-open and cancel a verified OTP step");
                authField(root, "authSignUpFullName").setText("Test User");
                authField(root, "authSignUpBirthDate").setText("31/02/2000");
                authField(root, "authSignUpFullName").requestFocus();
                click(root, "authSignUpContinue");
                assertFalse(completed.isDone());
                assertEquals("31/02/2000", authField(root, "authSignUpBirthDate").getText());
                authField(root, "authSignUpBirthDate").clear(); click(root, "authSignUpContinue");
                awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                assertEquals("", authField(root, "authSignInUsername").getText());
                assertEquals("", authField(root, "authSignInPassword").getText());
                assertFalse(auth.sessionStore().isAuthenticated());
                assertFalse(navigator.goBack());
            });
            assertTrue(requests.stream().noneMatch(path -> path.startsWith("DELETE")), requests.toString());
            assertEquals("completion-only", completed.get(5, TimeUnit.SECONDS).completionToken());
            assertNull(completed.get().dateOfBirth());
            assertEquals(List.of("POST /api/v1/auth/registrations", "POST /api/v1/auth/registrations/" + id + "/resend-code", "POST /api/v1/auth/registrations/" + id + "/verify",
                    "POST /api/v1/auth/registrations/" + id + "/complete"), requests.stream().filter(path -> path.startsWith("POST")).toList());
        } finally { server.stop(0); }
    }

    @Test
    void liveLoginRoutesTransitionRightsWithoutGrantingAChatSession() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        var bearer = new CompletableFuture<String>();
        server.createContext("/api/v1/auth/login", exchange -> {
            var request = json.readValue(exchange.getRequestBody(), LoginRequest.class);
            var response = request.username().equals("verify_user")
                    ? LoginResponse.emailVerificationRequired("email-only", Instant.now().plusSeconds(600), "v***@example.test", Instant.now().minusSeconds(1))
                    : LoginResponse.forcePasswordChangeRequired("password-only", Instant.now().plusSeconds(900));
            respond(exchange, 200, json.writeValueAsBytes(response));
        });
        server.createContext("/api/v1/auth/verify-account-email", exchange -> {
            bearer.complete(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        server.createContext("/api/v1/auth/force-password-change", exchange -> {
            assertEquals("Bearer password-only", exchange.getRequestHeaders().getFirst("Authorization"));
            assertEquals("Changed@123", json.readValue(exchange.getRequestBody(), ForcePasswordChangeRequest.class).newPassword());
            exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        server.createContext("/api/v1/auth/resend-account-email", exchange -> {
            assertEquals("Bearer email-only", exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, json.writeValueAsBytes(LoginResponse.emailVerificationRequired("email-only", Instant.now().plusSeconds(600), "v***@example.test", Instant.now().plusSeconds(60))));
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                java.time.Duration.ofSeconds(3), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                authField(root, "authSignInUsername").setText("verify_user");
                authField(root, "authSignInPassword").setText("Test@123"); click(root, "authSignInSubmit");
                awaitFx(() -> requireNode(root, "authSignInVerifyActions").isVisible());
                assertEquals("Email của tài khoản chưa được xác minh.", labelText(root, "authSignInFeedback"));
                click(root, "authSignInVerifyEmail");
                assertAuthRoute(navigator, UserViews.VERIFY_EMAIL);
                assertEquals("v***@example.test", labelText(root, "maskedEmail"));
                assertFalse(requireNode(root, "authVerifyChangeEmail").isVisible());
                click(root, "authVerifyResend");
                awaitFx(() -> ((Button) requireNode(root, "authVerifyResend")).getText().startsWith("Gửi lại mã ("));
                assertFalse(auth.sessionStore().isAuthenticated());
                authField(root, "authVerifyDigit1").setText("123456"); click(root, "authVerifySubmit");
                awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                authField(root, "authSignInUsername").setText("temporary_user");
                authField(root, "authSignInPassword").setText("Test@123"); click(root, "authSignInSubmit");
                awaitFx(() -> UserViews.FORCE_CHANGE_PASSWORD.equals(navigator.currentViewProperty().get()));
                assertFalse(auth.sessionStore().isAuthenticated());
                assertFalse(requireNode(root, "temporaryStep").isVisible());
                assertEquals("Lưu mật khẩu", ((Button) requireNode(root, "authForceContinue")).getText());
                authField(root, "authNewPassword").setText("Changed@123");
                authField(root, "authConfirmNewPassword").setText("Changed@123");
                click(root, "authForceContinue");
                awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                assertEquals("", authField(root, "authSignInUsername").getText());
                assertEquals("", authField(root, "authSignInPassword").getText());
                assertTrue(labelText(root, "authSignInSuccess").contains("thành công"));
            });
            assertEquals("Bearer email-only", bearer.get(5, TimeUnit.SECONDS));
        } finally { server.stop(0); }
    }

    @Test
    void signupFieldMessagesUpdateInPlaceAndEmailChangeShowsThirtySecondWait() throws Exception {
        withAuthWindow(PREVIEWS.getFirst(), (stage, navigator) -> {
            var root = navigator.getRoot();
            click(root, "authOpenSignUp");
            click(root, "authSignUpContinue");
            assertEquals("Vui lòng nhập tên đăng nhập.", labelText(root, "authSignUpUsernameError"));
            authField(root, "authSignUpUsername").setText("short");
            assertEquals("Tên đăng nhập phải có từ 6 đến 30 ký tự.", labelText(root, "authSignUpUsernameError"));
            authField(root, "authSignUpUsername").setText("invalid!");
            assertEquals("Chỉ dùng chữ cái không dấu, chữ số, dấu _ và dấu -.", labelText(root, "authSignUpUsernameError"));
            authField(root, "authSignUpUsername").setText("demo_user");
            click(root, "authSignUpContinue");
            click(root, "authSignUpContinue");
            assertEquals("Vui lòng nhập mật khẩu.", labelText(root, "authSignUpPasswordError"));
            assertEquals("Vui lòng nhập lại mật khẩu.", labelText(root, "authSignUpPasswordConfirmError"));
            authField(root, "authSignUpPassword").setText("Signup@123");
            authField(root, "authSignUpPasswordConfirm").setText("different");
            assertEquals("Mật khẩu nhập lại chưa khớp.", labelText(root, "authSignUpPasswordConfirmError"));
            authField(root, "authSignUpPasswordConfirm").setText("Signup@123");
            click(root, "authSignUpContinue");
            assertEquals("Gửi mã xác minh", ((Button) requireNode(root, "authSignUpContinue")).getText());
            click(root, "authSignUpContinue");
            assertEquals("Vui lòng nhập email.", labelText(root, "authSignUpEmailError"));
            authField(root, "authSignUpEmail").setText("bad");
            assertEquals("Vui lòng nhập email hợp lệ.", labelText(root, "authSignUpEmailError"));
            authField(root, "authSignUpEmail").setText("x".repeat(255));
            assertEquals("Email không được vượt quá 254 ký tự.", labelText(root, "authSignUpEmailError"));
            authField(root, "authSignUpEmail").setText("demo@example.test");
            click(root, "authSignUpContinue");
            click(root, "authVerifyChangeEmail");
            authField(root, "authSignUpEmail").setText("other@example.test");
            assertTrue(requireNode(root, "emailWait").isVisible());
            assertTrue(((Button) requireNode(root, "authSignUpContinue")).isDisabled());
            assertEquals("demo_user", ((TextInputControl) requireNode(root, "authSignUpUsername")).getText());
            assertEquals("Signup@123", ((TextInputControl) requireNode(root, "authSignUpPassword")).getText());
            click(root, "backButton");
            assertAuthRoute(navigator, UserViews.SIGN_IN);

            click(root, "authOpenSignUp");
            authField(root, "authSignUpUsername").setText("demo_user"); click(root, "authSignUpContinue");
            authField(root, "authSignUpPassword").setText("Signup@123");
            authField(root, "authSignUpPasswordConfirm").setText("Signup@123"); click(root, "authSignUpContinue");
            authField(root, "authSignUpEmail").setText("demo@example.test"); click(root, "authSignUpContinue");
            authField(root, "authVerifyDigit1").setText("123456"); click(root, "authVerifySubmit");
            click(root, "authSignUpContinue");
            assertEquals("Vui lòng nhập họ tên.", labelText(root, "authSignUpFullNameError"));
            authField(root, "authSignUpFullName").setText("x".repeat(101));
            assertEquals("Họ tên không được vượt quá 100 ký tự.", labelText(root, "authSignUpFullNameError"));
            authField(root, "authSignUpAddress").setText("x".repeat(256));
            assertEquals("Địa chỉ không được vượt quá 255 ký tự.", labelText(root, "authSignUpAddressError"));
            authField(root, "authSignUpBirthDate").setText("31/02/2000");
            assertEquals("Ngày sinh không hợp lệ.", labelText(root, "authSignUpBirthDateError"));
            assertEquals("31/02/2000", authField(root, "authSignUpBirthDate").getText());
            authField(root, "authSignUpBirthDate").setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(1)
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu")));
            assertEquals("Ngày sinh không được ở tương lai.", labelText(root, "authSignUpBirthDateError"));
            assertFalse(navigator.goBack(), "Verified registration must not have a stale OTP history entry");
        });
    }

    @Test
    void loginDisablesAllActionsThenCountsDownServerRetryAfterWithoutAutomaticRetry() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        var release = new CountDownLatch(1);
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/v1/auth/login", exchange -> {
            requests.incrementAndGet();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); } catch (InterruptedException error) { throw new IOException(error); }
            exchange.getResponseHeaders().add("Retry-After", "2");
            respond(exchange, 429, json.writeValueAsBytes(ApiError.of(ErrorCode.RATE_LIMITED, "Chờ", Instant.now(), "/auth/login", "test")));
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                authField(root, "authSignInUsername").setText("demo_user");
                authField(root, "authSignInPassword").setText("Signup@123");
                click(root, "authSignInSubmit");
                awaitFx(() -> requireNode(root, "authSignInSubmit").isDisabled());
                for (String id : List.of("authSignInUsername", "authSignInPassword", "authSignInPasswordVisible", "authSignInShowPassword", "authOpenSignUp", "authOpenForgotPassword", "authSignInSubmit")) {
                    assertTrue(requireNode(root, id).isDisabled(), id);
                }
                assertEquals("Loading...", ((Button) requireNode(root, "authSignInSubmit")).getText());
                release.countDown();
                awaitFx(() -> requireNode(root, "authSignInFeedback").isVisible());
                assertTrue(labelText(root, "authSignInFeedback").contains("giây"));
                assertTrue(requireNode(root, "authSignInSubmit").isDisabled());
                assertEquals("demo_user", authField(root, "authSignInUsername").getText());
                assertEquals("", authField(root, "authSignInPassword").getText());
                awaitFx(() -> !requireNode(root, "authSignInSubmit").isDisabled());
                assertEquals(1, requests.get());
                click(root, "authOpenForgotPassword");
                assertAuthRoute(navigator, UserViews.FORGOT_PASSWORD);
                assertEquals("demo_user", authField(root, "authForgotUsername").getText());
                assertEquals(1, requests.get(), "Opening forgot-password must not submit a request");
            });
        } finally { release.countDown(); server.stop(0); }
    }

    @Test
    void networkFailureKeepsUsernameButClearsPasswordAndNeverShowsSuccess() throws Exception {
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:9"), java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(1), null, null));
        withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
            var root = navigator.getRoot();
            authField(root, "authSignInUsername").setText("demo_user");
            authField(root, "authSignInPassword").setText("Signup@123"); click(root, "authSignInSubmit");
            awaitFx(() -> requireNode(root, "authSignInFeedback").isVisible());
            assertEquals("Chưa thể xác nhận đăng nhập. Kiểm tra kết nối rồi thử lại.", labelText(root, "authSignInFeedback"));
            assertEquals("demo_user", authField(root, "authSignInUsername").getText());
            assertEquals("", authField(root, "authSignInPassword").getText());
            assertFalse(requireNode(root, "authSignInSuccess").isVisible());
        });
    }

    @Test
    void registrationCancellationWaitsForConfirmationAndSendsOneDeletePerClick() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        UUID id = UUID.randomUUID();
        server.createContext("/api/v1/auth/registrations/" + id, exchange -> {
            assertEquals("DELETE", exchange.getRequestMethod());
            if (requests.incrementAndGet() == 1) {
                respond(exchange, 503, json.writeValueAsBytes(ApiError.of(ErrorCode.SERVICE_UNAVAILABLE, "Thử lại", Instant.now(), "/auth/registrations", "test")));
            } else { exchange.sendResponseHeaders(204, -1); exchange.close(); }
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var now = Instant.now();
                navigator.reset(UserViews.VERIFY_EMAIL, new UserViewInputs.RegistrationVerification(
                        new RegistrationChallengeResponse(id, "d***@example.test", now.plusSeconds(1800), now.plusSeconds(600), now.plusSeconds(60)),
                        ignored -> {}, () -> {}, () -> navigator.reset(UserViews.SIGN_IN)));
                var root = navigator.getRoot();
                click(root, "authVerifyCancel");
                awaitFx(() -> requireNode(root, "feedback").isVisible());
                assertAuthRoute(navigator, UserViews.VERIFY_EMAIL);
                assertTrue(labelText(root, "feedback").startsWith("Chưa hủy được"));
                assertEquals(1, requests.get());
                click(root, "authVerifyCancel");
                awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                assertEquals(2, requests.get());
            });
            assertEquals(2, requests.get(), "Leaving the confirmed cancellation must not send another DELETE");
        } finally { server.stop(0); }
    }

    @Test
    void staleUsernameAvailabilityCannotOverwriteTheNewUsernameResult() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        var oldStarted = new CompletableFuture<Void>();
        var oldFinished = new CompletableFuture<Void>();
        var newFinished = new CompletableFuture<Void>();
        var releaseOld = new CountDownLatch(1);
        var json = JsonMapper.builder().build();
        server.createContext("/api/v1/auth/registrations/username-availability", exchange -> {
            boolean old = exchange.getRequestURI().getQuery().contains("old_user");
            if (old) {
                oldStarted.complete(null);
                try { releaseOld.await(5, TimeUnit.SECONDS); } catch (InterruptedException error) { throw new IOException(error); }
            }
            respond(exchange, 200, json.writeValueAsBytes(new UsernameAvailabilityResponse(!old)));
            (old ? oldFinished : newFinished).complete(null);
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                click(root, "authOpenSignUp");
                authField(root, "authSignUpUsername").setText("old_user");
                awaitFx(oldStarted::isDone);
                authField(root, "authSignUpUsername").setText("new_user");
                awaitFx(newFinished::isDone);
                releaseOld.countDown();
                awaitFx(oldFinished::isDone);
                var drained = new CompletableFuture<Void>();
                var delay = new javafx.animation.PauseTransition(Duration.millis(200));
                delay.setOnFinished(event -> drained.complete(null)); delay.play();
                awaitFx(drained::isDone);
                assertFalse(requireNode(root, "authSignUpUsernameError").isVisible());
                click(root, "authSignUpContinue");
                awaitFx(() -> requireNode(root, "passwordStep").isVisible());
                assertEquals("new_user", ((TextInputControl) requireNode(root, "authSignUpUsername")).getText());
            });
        } finally { releaseOld.countDown(); server.stop(0); executor.close(); }
    }

    @Test
    void closingAnAbandonedRegistrationAttemptsCancellationWithoutClaimingSuccess() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        UUID id = UUID.randomUUID();
        var cancelled = new CompletableFuture<Void>();
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/v1/auth/registrations/" + id, exchange -> {
            assertEquals("DELETE", exchange.getRequestMethod());
            requests.incrementAndGet();
            exchange.sendResponseHeaders(204, -1); exchange.close(); cancelled.complete(null);
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var now = Instant.now();
                navigator.reset(UserViews.VERIFY_EMAIL, new UserViewInputs.RegistrationVerification(
                        new RegistrationChallengeResponse(id, "d***@example.test", now.plusSeconds(1800), now.plusSeconds(600), now.plusSeconds(60)),
                        ignored -> {}, () -> {}, () -> {}));
            });
            cancelled.get(5, TimeUnit.SECONDS);
            assertEquals(1, requests.get());
        } finally { server.stop(0); }
    }

    @Test
    void liveForgotPasswordUsesUniformAcceptedCopyThenVerifiesTemporaryPasswordAndSaves() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        var resets = new java.util.concurrent.atomic.AtomicInteger();
        var verified = new java.util.concurrent.atomic.AtomicInteger();
        var saved = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/v1/auth/password-resets", exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/verify")) {
                var body = json.readValue(exchange.getRequestBody(), VerifyTemporaryPasswordRequest.class);
                assertEquals("demo_user", body.username());
                assertEquals("Temporary@123", body.temporaryPassword());
                verified.incrementAndGet();
                respond(exchange, 200, json.writeValueAsBytes(LoginResponse.forcePasswordChangeRequired("reset-transition", Instant.now().plusSeconds(600))));
            } else {
                var body = json.readValue(exchange.getRequestBody(), PasswordResetRequest.class);
                assertEquals("demo_user", body.username());
                assertEquals("demo@example.test", body.email());
                if (resets.incrementAndGet() == 1) {
                    exchange.getResponseHeaders().set("Retry-After", "1");
                    respond(exchange, 429, json.writeValueAsBytes(ApiError.of(ErrorCode.RATE_LIMITED, "Thử lại sau", Instant.now(), "/password-resets", "test")));
                    return;
                }
                respond(exchange, 202, json.writeValueAsBytes(new PasswordResetAcceptedResponse("ACCEPTED", "Nếu thông tin khớp, bạn sẽ nhận được email hướng dẫn.")));
            }
        });
        server.createContext("/api/v1/auth/force-password-change", exchange -> {
            assertEquals("Bearer reset-transition", exchange.getRequestHeaders().getFirst("Authorization"));
            saved.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                var root = navigator.getRoot();
                click(root, "authOpenForgotPassword");
                click(root, "authForgotContinue");
                assertEquals("Nhập tên đăng nhập", labelText(root, "authForgotUsernameError"));
                authField(root, "authForgotUsername").setText("demo_user");
                click(root, "authForgotContinue");
                assertFalse(requireNode(root, "authForgotMaskedEmail").isVisible());
                click(root, "authForgotContinue");
                assertEquals("Nhập email hợp lệ", labelText(root, "authForgotEmailError"));
                authField(root, "authForgotEmail").setText("demo@example.test");
                click(root, "authForgotContinue");
                awaitFx(() -> requireNode(root, "formError").isVisible());
                assertTrue(labelText(root, "formError").contains("Thử lại sau"));
                assertTrue(requireNode(root, "authForgotContinue").isDisabled());
                awaitFx(() -> !requireNode(root, "authForgotContinue").isDisabled());
                click(root, "authForgotContinue");
                awaitFx(() -> requireNode(root, "checkEmailStep").isVisible());
                assertTrue(labelText(root, "stepHelp").contains("Nếu thông tin khớp"));
                assertTrue(((Button) requireNode(root, "authForgotResend")).getText().startsWith("Gửi lại sau "));
                assertEquals(2, resets.get());
                click(root, "authForgotContinue");
                assertAuthRoute(navigator, UserViews.FORCE_CHANGE_PASSWORD);
                click(root, "authForceContinue");
                assertEquals("Nhập mật khẩu tạm", labelText(root, "authTemporaryPasswordError"));
                authField(root, "authTemporaryPassword").setText("Temporary@123");
                click(root, "authForceContinue");
                assertEquals("Đang xác nhận...", ((Button) requireNode(root, "authForceContinue")).getText());
                assertTrue(requireNode(root, "temporaryStep").isDisabled());
                ((Button) requireNode(root, "authForceContinue")).fire();
                awaitFx(() -> requireNode(root, "passwordStep").isVisible());
                assertEquals("", ((TextInputControl) requireNode(root, "authTemporaryPassword")).getText());
                authField(root, "authNewPassword").setText("Changed@123");
                authField(root, "authConfirmNewPassword").setText("Changed@123");
                click(root, "authForceContinue");
                awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                assertEquals(1, verified.get()); assertEquals(1, saved.get());
                assertFalse(auth.sessionStore().isAuthenticated());
            });
        } finally { server.stop(0); }
    }

    @Test
    void profileEmailOtpStaysInProfileDialogWithNewEmailOrCancellation() throws Exception {
        for (boolean cancel : List.of(false, true)) {
            try (var fixture = new EmailFixture()) {
                withAuthWindow(PREVIEWS.getFirst(), fixture.auth, (stage, navigator) -> {
                    var root = openEmailChallenge(navigator);
                    assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
                    assertFalse(requireNode(root, "profileDetails").isVisible());
                    assertFalse(requireNode(root, "authVerifyChangeEmail").isVisible());
                    assertEquals("n***@example.test", labelText(root, "maskedEmail"));
                    captureAuth((Stage) root.getScene().getWindow(), "U-DLG-01-email-verification");
                    if (cancel) {
                        click(root, "authVerifyCancel");
                    } else {
                        click(root, "authVerifyResend");
                        awaitFx(() -> fixture.resends.get() == 1 && !requireNode(root, "authVerifyCancel").isDisabled());
                        assertTrue(requireNode(root, "authVerifyResend").isDisabled());
                        authField(root, "authVerifyDigit1").setText("123456");
                        click(root, "authVerifySubmit");
                    }
                    awaitFx(() -> requireNode(root, "profileDetails").isVisible());
                    var profile = profileDialogRoot();
                    assertSame(root, profile, "Email flow must not replace the profile dialog or navigate to auth");
                    String expected = cancel ? "alice@example.test" : "new@example.test";
                    awaitFx(() -> ((TextInputControl) profile.lookup("#email")).getText().equals(expected));
                    assertEquals(expected, fixture.auth.sessionStore().sessionInfo().orElseThrow().user().email());
                    if (cancel) assertEquals(1, fixture.cancels.get());
                    else {
                        assertEquals("Đã cập nhật email", ((Label) profile.lookup("#profileNotice")).getText());
                        captureAuth((Stage) profile.getScene().getWindow(), "U-DLG-01-email-updated");
                    }
                });
            }
        }
    }

    @Test
    void profileEmailConflictExpiryAndSessionLossNeverClaimSuccess() throws Exception {
        for (int status : List.of(409, 410, 401, 403)) {
            try (var fixture = new EmailFixture()) {
                fixture.verifyStatus.set(status);
                withAuthWindow(PREVIEWS.getFirst(), fixture.auth, (stage, navigator) -> {
                    var root = openEmailChallenge(navigator);
                    authField(root, "authVerifyDigit1").setText("123456");
                    click(root, "authVerifySubmit");
                    if (status == 401 || status == 403) {
                        awaitFx(() -> UserViews.SIGN_IN.equals(navigator.currentViewProperty().get()));
                        assertFalse(fixture.auth.sessionStore().isAuthenticated());
                        assertTrue(labelText(navigator.getRoot(), "authSignInFeedback").contains("Phiên"));
                    } else {
                        awaitFx(() -> requireNode(root, "profileDetails").isVisible());
                        var profile = profileDialogRoot();
                        assertSame(root, profile);
                        awaitFx(() -> ((TextInputControl) profile.lookup("#email")).getText().equals("alice@example.test"));
                        assertEquals(status == 409 ? "Không thể sử dụng email này" : "Yêu cầu đã hết hạn", ((Label) profile.lookup("#profileNotice")).getText());
                        assertTrue(fixture.auth.sessionStore().isAuthenticated());
                    }
                });
            }
        }
    }

    @Test
    void offlineEmailPreviewUsesBothModalStepsAndCancelPreservesOldEmail() throws Exception {
        for (var preview : PREVIEWS) {
            withAuthWindow(preview, (stage, navigator) -> {
                navigator.reset(UserViews.CONVERSATIONS);
                var dialog = navigator.showModal(UserViews.PROFILE);
                var root = dialog.getDialogPane();
                String previous = ((TextInputControl) requireNode(root, "email")).getText();
                click(root, "changeEmailButton");
                assertFalse(requireNode(root, "profileDetails").isVisible());
                click(root, "cancelEmailChange");
                assertEquals(previous, authField(root, "email").getText());
                click(root, "changeEmailButton");
                var eye = assertInstanceOf(org.kordamp.ikonli.javafx.FontIcon.class, ((Button) requireNode(root, "showEmailPassword")).getGraphic());
                assertEquals("fth-eye-off", eye.getIconLiteral());
                assertTrue(eye.getIconSize() > 0);
                captureAuth((Stage) root.getScene().getWindow(), "U-DLG-01-email-change-preview" + preview.suffix());
                authField(root, "newEmail").setText("preview.new@example.test");
                authField(root, "emailPassword").setText("Preview@123");
                click(root, "updateEmail");
                assertTrue(requireNode(root, "emailVerification").isVisible());
                captureAuth((Stage) root.getScene().getWindow(), "U-DLG-01-email-verify-preview" + preview.suffix());
                assertTrue(requireNode(root, "authVerifySubmit").isDisabled());
                assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
                assertEquals(previous, ((TextInputControl) requireNode(root, "email")).getText());
                authField(root, "authVerifyDigit1").setText("123456");
                click(root, "authVerifySubmit");
                assertEquals("preview.new@example.test", authField(root, "email").getText());
                assertEquals("Đã cập nhật email", labelText(root, "profileNotice"));
            });
        }
    }


    @Test
    void temporaryStepShowsInvalidExpiredAndRateLimitedErrorsWithoutAdvancing() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var json = JsonMapper.builder().build();
        server.createContext("/api/v1/auth/password-resets/verify", exchange -> {
            String password = json.readValue(exchange.getRequestBody(), VerifyTemporaryPasswordRequest.class).temporaryPassword();
            int status = password.equals("expired") ? 410 : password.equals("rate") ? 429 : 400;
            if (status == 429) exchange.getResponseHeaders().set("Retry-After", "1");
            respond(exchange, status, json.writeValueAsBytes(ApiError.of(status == 410 ? ErrorCode.RESOURCE_EXPIRED : status == 429 ? ErrorCode.RATE_LIMITED : ErrorCode.VALIDATION_ERROR,
                    status == 410 ? "Mật khẩu tạm đã hết hạn" : status == 429 ? "Thử lại sau" : "Mật khẩu tạm không hợp lệ", Instant.now(), "/password-resets/verify", "test")));
        });
        server.start();
        var auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
        try {
            withAuthWindow(PREVIEWS.getFirst(), auth, (stage, navigator) -> {
                navigator.reset(UserViews.FORCE_CHANGE_PASSWORD, new UserViewInputs.ForgotUsername("demo_user"));
                var root = navigator.getRoot();
                for (String password : List.of("wrong", "expired", "rate")) {
                    authField(root, "authTemporaryPassword").setText(password);
                    click(root, "authForceContinue");
                    if (password.equals("rate")) {
                        awaitFx(() -> requireNode(root, "formError").isVisible());
                        assertTrue(labelText(root, "formError").contains("Thử lại sau"));
                        assertTrue(requireNode(root, "authForceContinue").isDisabled());
                        awaitFx(() -> !requireNode(root, "authForceContinue").isDisabled());
                    } else {
                        awaitFx(() -> requireNode(root, "authTemporaryPasswordError").isVisible());
                        assertEquals(password.equals("expired") ? "Mật khẩu tạm đã hết hạn" : "Mật khẩu tạm không hợp lệ", labelText(root, "authTemporaryPasswordError"));
                    }
                    assertFalse(requireNode(root, "passwordStep").isVisible());
                    assertFalse(auth.sessionStore().isAuthenticated());
                }
            });
        } finally { server.stop(0); }
    }

    private static Parent openEmailChallenge(ViewNavigator navigator) {
        navigator.reset(UserViews.CONVERSATIONS);
        var dialog = navigator.showModal(UserViews.PROFILE);
        var profile = dialog.getDialogPane();
        awaitFx(() -> ((TextInputControl) profile.lookup("#email")).getText().equals("alice@example.test"));
        click(profile, "changeEmailButton");
        assertFalse(requireNode(profile, "profileDetails").isVisible(), "Email form must be a separate profile step, not an inline inset");
        assertEquals("Gửi mã xác minh", ((Button) requireNode(profile, "updateEmail")).getText());
        captureEmailForm(profile);
        authField(profile, "newEmail").setText("new@example.test");
        authField(profile, "emailPassword").setText("Current@123");
        click(profile, "showEmailPassword");
        assertEquals("Current@123", authField(profile, "emailPasswordVisible").getText());
        click(profile, "showEmailPassword");
        click(profile, "updateEmail");
        awaitFx(() -> requireNode(profile, "emailVerification").isVisible());
        assertEquals(UserViews.CONVERSATIONS, navigator.currentViewProperty().get());
        assertFalse(navigator.canGoBackProperty().get(), "Email verification must not add an auth screen to workspace history");
        return profile;
    }

    private static void captureEmailForm(Parent profile) {
        try { captureAuth((Stage) profile.getScene().getWindow(), "U-DLG-01-email-change"); }
        catch (Exception error) { throw new AssertionError(error); }
    }

    private static Parent profileDialogRoot() {
        return javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing)
                .map(window -> window.getScene().getRoot()).filter(root -> root.lookup("#profileSave") != null).findFirst().orElse(null);
    }

    private static final class EmailFixture implements AutoCloseable {
        final HttpServer server;
        final UserAuthService auth;
        final java.util.concurrent.atomic.AtomicInteger verifyStatus = new java.util.concurrent.atomic.AtomicInteger(200);
        final java.util.concurrent.atomic.AtomicInteger resends = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger cancels = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicReference<String> email = new java.util.concurrent.atomic.AtomicReference<>("alice@example.test");
        final tools.jackson.databind.json.JsonMapper json = JsonMapper.builder().build();
        EmailFixture() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/profile", exchange -> respond(exchange, 200, json.writeValueAsBytes(profile())));
            server.createContext("/api/v1/profile/email-change", exchange -> {
                var path = exchange.getRequestURI().getPath();
                if (exchange.getRequestMethod().equals("DELETE")) {
                    cancels.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close();
                } else if (path.endsWith("/verify")) {
                    int status = verifyStatus.get();
                    if (status == 200) { email.set("new@example.test"); respond(exchange, 200, json.writeValueAsBytes(profile())); }
                    else { respond(exchange, status, json.writeValueAsBytes(ApiError.of(
                            status == 409 ? ErrorCode.EMAIL_ALREADY_EXISTS : status == 410 ? ErrorCode.RESOURCE_EXPIRED : status == 401 ? ErrorCode.UNAUTHORIZED : ErrorCode.ACCOUNT_LOCKED,
                            "Phiên hoặc yêu cầu không còn hợp lệ", Instant.now(), path, "test"))); }
                } else {
                    boolean resend = path.endsWith("/resend");
                    if (resend) resends.incrementAndGet();
                    respond(exchange, 200, json.writeValueAsBytes(new com.chatsystem.common.dto.profile.EmailChangeChallengeResponse(
                            "n***@example.test", Instant.now().plusSeconds(600), Instant.now().plusSeconds(resend ? 60 : -1))));
                }
            });
            server.start();
            auth = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(5), null, null));
            auth.sessionStore().updateSession("profile-session", new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT, Instant.now(),
                    new AuthenticatedUserSummary(UUID.randomUUID(), "alice01", "Alice", email.get(), UserRole.USER, AccountStatus.ACTIVE, true)));
        }
        private com.chatsystem.common.dto.profile.ProfileData profile() {
            return new com.chatsystem.common.dto.profile.ProfileData("alice01", email.get(), "Alice", null, null, null);
        }
        @Override public void close() { server.stop(0); }
    }

    private static void digitsClear(Parent root) {
        for (int i = 1; i <= 6; i++) { authField(root, "authVerifyDigit" + i).clear(); }
    }

    private static void assertAuthRoute(ViewNavigator navigator, View expected) {
        assertEquals(expected, navigator.currentViewProperty().get());
        assertRail(navigator.getRoot(), false);
    }

    private static void assertRail(Parent root, boolean shown) {
        var rail = requireNode(root, "workspaceRail");
        assertEquals(shown, rail.isVisible(), "Rail visibility");
        assertEquals(shown, rail.isManaged(), "Hidden rail must not occupy layout width");
    }

    private static void assertReadableSubmit(Button button, Preview preview) {
        assertFalse(button.isDisabled());
        var background = button.getBackground();
        assertNotNull(background, preview + ": sign-in button must have a resolved background");
        assertFalse(background.getFills().isEmpty(), preview + ": sign-in button must have a background fill");
        var fill = assertInstanceOf(Color.class, background.getFills().getLast().getFill());
        var text = assertInstanceOf(Color.class, button.getTextFill());
        assertEquals(1.0, fill.getOpacity(), preview + ": sign-in button fill must be opaque");
        assertEquals(1.0, text.getOpacity(), preview + ": sign-in button text must be opaque");
        double fillLuminance = luminance(fill);
        double textLuminance = luminance(text);
        double contrast = (Math.max(fillLuminance, textLuminance) + 0.05)
                / (Math.min(fillLuminance, textLuminance) + 0.05);
        assertTrue(contrast >= 4.5, () -> preview + ": sign-in text contrast was " + contrast);
    }

    private static double luminance(Color color) {
        return 0.2126 * linearChannel(color.getRed()) + 0.7152 * linearChannel(color.getGreen())
                + 0.0722 * linearChannel(color.getBlue());
    }

    private static double linearChannel(double channel) {
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    private static void assertPreviewResendDisabled(Parent root, String id) {
        var button = assertInstanceOf(Button.class, shownNode(root, id));
        assertTrue(button.isDisabled(), id + " must not offer to resend in the offline preview");
    }

    private static void click(Parent root, String id) {
        var button = assertInstanceOf(Button.class, shownNode(root, id), id);
        assertFalse(button.isDisabled(), id + " should be enabled");
        button.fire();
    }

    private static TextInputControl authField(Parent root, String id) {
        return assertInstanceOf(TextInputControl.class, shownNode(root, id), id);
    }

    private static Node shownNode(Parent root, String id) {
        var node = requireNode(root, id);
        for (Node ancestor = node; ancestor != null; ancestor = ancestor.getParent()) {
            assertTrue(ancestor.isVisible(), id + " should be visible");
        }
        return node;
    }

    private static Node requireNode(Parent root, String id) {
        root.applyCss();
        root.layout();
        var node = root.lookup("#" + id);
        assertNotNull(node, id);
        return node;
    }

    private static String labelText(Parent root, String id) {
        return assertInstanceOf(Label.class, shownNode(root, id)).getText();
    }

    private static void assertPasswordRulesShown(Parent root) {
        for (String id : List.of("ruleLength", "ruleUpper", "ruleLower", "ruleDigit", "ruleSymbol")) {
            assertFalse(labelText(root, id).isBlank(), id);
        }
    }

    private static void withAuthWindow(Preview preview, AuthWindowAction action) throws Exception {
        withAuthWindow(preview, null, action);
    }

    private static void withAuthWindow(Preview preview, UserAuthService auth, AuthWindowAction action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> {
            var navigator = auth == null ? UserApplication.createNavigator() : UserApplication.createNavigator(auth);
            Stage stage = new Stage();
            try {
                navigator.themes().setMode(preview.mode());
                stage.setScene(new Scene(navigator.getRoot(), preview.width(), preview.height()));
                stage.show();
                action.run(stage, navigator);
            } finally {
                navigator.close();
                stage.close();
            }
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private static void awaitFx(BooleanSupplier condition) {
        Object key = new Object();
        Timeline timeline = new Timeline();
        timeline.getKeyFrames().add(new KeyFrame(Duration.millis(25), event -> {
            if (condition.getAsBoolean()) {
                timeline.stop();
                Platform.exitNestedEventLoop(key, true);
            }
        }));
        timeline.setCycleCount(200);
        timeline.setOnFinished(event -> Platform.exitNestedEventLoop(key, false));
        timeline.play();
        try {
            assertEquals(true, Platform.enterNestedEventLoop(key), "Timed out waiting for auth response");
        } finally {
            timeline.stop();
        }
    }

    private record Preview(int width, int height, Mode mode, String suffix) {
        private String signInImage() {
            String name = width == 1024 ? "user-auth-small" : "U-SCR-01-sign-in";
            return mode == Mode.DARK ? name + "-dark" : name;
        }
    }

    @FunctionalInterface
    private interface AuthWindowAction {
        void run(Stage stage, ViewNavigator navigator) throws Exception;
    }

    private static void captureAuth(Stage stage, String name) throws Exception {
        if (!Boolean.getBoolean("chatsystem.capture")) {
            return;
        }
        // Auth steps can mutate an attached ScrollPane. Capture on the next JavaFX pulse.
        var key = new Object();
        stage.getScene().snapshot(result -> {
            Platform.exitNestedEventLoop(key, result.getImage());
            return null;
        }, null);
        var image = (WritableImage) Platform.enterNestedEventLoop(key);
        BufferedImage output = new BufferedImage((int) image.getWidth(), (int) image.getHeight(),
                BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < output.getHeight(); y++) {
            for (int x = 0; x < output.getWidth(); x++) {
                output.setRGB(x, y, image.getPixelReader().getArgb(x, y));
            }
        }
        Path directory = Path.of("target", "screenshots");
        Files.createDirectories(directory);
        assertTrue(ImageIO.write(output, "png", directory.resolve(name + ".png").toFile()));
    }
}
