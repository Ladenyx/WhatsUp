package com.chatsystem.user.controller.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.service.UserChatService;
import java.time.Instant;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.util.Duration;

public final class SignInController extends AuthFormController {
    @FXML private TextField authSignInUsername, authSignInPasswordVisible;
    @FXML private PasswordField authSignInPassword;
    @FXML private Label authSignInFeedback, authSignInSuccess, authSignInUsernameError, authSignInPasswordError;
    @FXML private Button authSignInShowPassword, authSignInSubmit, authOpenSignUp, authOpenForgotPassword;
    @FXML private HBox authSignInVerifyActions;
    private SubmitActionGuard submitGuard;
    private final Timeline timer = new Timeline();
    private Instant lockedUntil;
    private LoginResponse transition;
    private boolean busy;
    private UserChatService startingChat;

    @FXML private void initialize() {
        bridge(authSignInPassword, authSignInPasswordVisible, authSignInShowPassword);
        authSignInUsername.textProperty().addListener((observable, before, text) -> showMessage(authSignInUsernameError, ""));
        authSignInPassword.textProperty().addListener((observable, before, text) -> showMessage(authSignInPasswordError, ""));
        submitGuard = new SubmitActionGuard(() -> navigator, value -> {
            busy = value;
            authSignInUsername.setDisable(value);
            authSignInPassword.setDisable(value);
            authSignInPasswordVisible.setDisable(value);
            authSignInShowPassword.setDisable(value);
            authOpenSignUp.setDisable(value);
            authOpenForgotPassword.setDisable(value);
            updateControls();
        });
        timer.getKeyFrames().add(new KeyFrame(Duration.seconds(1), event -> updateControls()));
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    @Override void enter() {
        transition = null;
        authSignInUsername.clear();
        authSignInPassword.clear();
        show(authSignInVerifyActions, false);
        showMessage(authSignInFeedback, "");
        showMessage(authSignInSuccess, "");
        showMessage(authSignInUsernameError, "");
        showMessage(authSignInPasswordError, "");
        timer.play();
        updateControls();
    }

    @Override public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        if (input == UserViewInputs.SignInNotice.REQUEST_EXPIRED) { error("Yêu cầu đã hết hạn. Vui lòng bắt đầu lại."); }
        if (input instanceof UserViewInputs.SignInReason reason) { error(reason.message()); }
        if (input instanceof UserViewInputs.RegisteredUser) {
            showMessage(authSignInSuccess, "Đăng ký thành công. Bạn có thể đăng nhập.");
        } else if (input == UserViewInputs.SignInNotice.EMAIL_VERIFIED) {
            showMessage(authSignInSuccess, "Xác minh email thành công. Bạn có thể đăng nhập.");
        } else if (input == UserViewInputs.SignInNotice.PASSWORD_CHANGED) {
            showMessage(authSignInSuccess, "Đặt mật khẩu mới thành công. Vui lòng đăng nhập lại.");
        }
    }

    @FXML private void submit() {
        if (busy || secondsUntil(lockedUntil) > 0 || transition != null) { return; }
        showMessage(authSignInSuccess, "");
        String username = authSignInUsername.getText().strip();
        String password = authSignInPassword.getText();
        showMessage(authSignInUsernameError, username.isEmpty() ? "Vui lòng nhập tên đăng nhập." : "");
        showMessage(authSignInPasswordError, password.isEmpty() ? "Vui lòng nhập mật khẩu." : "");
        if (username.isEmpty() || password.isEmpty()) {
            (username.isEmpty() ? authSignInUsername : authSignInPassword).requestFocus();
            return;
        }
        var service = UserApplication.getAuthService(navigator);
        if (service.isEmpty()) { go(UserViews.CONVERSATIONS); return; }
        var auth = service.orElseThrow();
        showMessage(authSignInFeedback, "");
        submitGuard.submit(() -> auth.login(username, password), response -> {
            authSignInPassword.clear();
            switch (response.nextAction()) {
                case SESSION_GRANTED -> {
                    if (UserApplication.isLiveMode()) startingChat = UserApplication.newChatSession(auth);
                    if (!auth.acceptLogin(response)) {
                        if (startingChat != null) { UserApplication.closeChatSession(); startingChat = null; }
                        error("Không thể mở phiên người dùng. Vui lòng thử lại.");
                    } else if (startingChat == null) {
                        go(UserViews.CONVERSATIONS);
                    } else {
                        submitGuard.submit(startingChat::initializeSession, ignored -> {
                            startingChat = null;
                            go(UserViews.CONVERSATIONS);
                        }, failure -> {
                            UserApplication.closeChatSession(); startingChat = null;
                            failed(failure);
                        });
                    }
                }
                case EMAIL_VERIFICATION_REQUIRED -> {
                    transition = response;
                    error("Email của tài khoản chưa được xác minh.");
                    show(authSignInVerifyActions, true);
                    updateControls();
                }
                case FORCE_PASSWORD_CHANGE_REQUIRED -> navigator.reset(UserViews.FORCE_CHANGE_PASSWORD,
                        new UserViewInputs.AuthTransition(response, username));
            }
        }, this::failed);
    }

    private void failed(LoadFailure failure) {
        authSignInPassword.clear();
        if (failure.errorCode() == ErrorCode.RATE_LIMITED) {
            lockedUntil = retryAt(failure);
            error(failure.message());
            updateControls();
        } else if (failure.errorCode() == ErrorCode.RESOURCE_EXPIRED) {
            error("Mật khẩu tạm không hợp lệ hoặc đã hết hạn. Vui lòng yêu cầu lại.");
        } else if (failure.httpStatus() == 401) {
            error("Tên đăng nhập hoặc mật khẩu không đúng.");
        } else if (failure.httpStatus() == 0) {
            error("Chưa thể xác nhận đăng nhập. Kiểm tra kết nối rồi thử lại.");
        } else { error(failure.message()); }
    }

    private void error(String message) {
        showMessage(authSignInSuccess, "");
        showMessage(authSignInFeedback, message);
        authSignInFeedback.requestFocus();
    }

    private void updateControls() {
        long seconds = secondsUntil(lockedUntil);
        authSignInSubmit.setDisable(busy || seconds > 0 || transition != null);
        authSignInSubmit.setText(busy ? "Loading..." : "Đăng nhập");
        if (seconds > 0) { error("Tạm khóa đăng nhập do thử sai. Thử lại sau " + seconds + " giây."); }
        else if (lockedUntil != null) { lockedUntil = null; showMessage(authSignInFeedback, "Bạn có thể thử đăng nhập lại."); }
    }

    @FXML private void verifyEmail() {
        if (transition != null) {
            navigator.reset(UserViews.VERIFY_EMAIL, new UserViewInputs.AuthTransition(transition, authSignInUsername.getText().strip()));
        }
    }
    @FXML private void backToLogin() {
        transition = null;
        show(authSignInVerifyActions, false);
        showMessage(authSignInFeedback, "");
        updateControls();
        authSignInUsername.requestFocus();
    }
    @FXML private void openSignUp() { if (!busy) { go(UserViews.SIGN_UP); } }
    @FXML private void openForgotPassword() {
        if (!busy) { navigator.reset(UserViews.FORGOT_PASSWORD, new UserViewInputs.ForgotUsername(authSignInUsername.getText().strip())); }
    }
    @Override public void onLeave() {
        timer.stop(); submitGuard.cancel(); authSignInPassword.clear(); transition = null;
        if (startingChat != null) { UserApplication.closeChatSession(); startingChat = null; }
    }
}
