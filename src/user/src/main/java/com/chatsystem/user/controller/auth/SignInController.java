package com.chatsystem.user.controller.auth;

import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;

public final class SignInController extends AuthFormController {
    @FXML private TextField authSignInUsername;
    @FXML private PasswordField authSignInPassword;
    @FXML private TextField authSignInPasswordVisible;
    @FXML private Label authSignInFeedback, authSignInSuccess;
    @FXML private Button authSignInShowPassword, authSignInSubmit;
    private SubmitActionGuard submitGuard;

    @FXML
    private void initialize() {
        bridge(authSignInPassword, authSignInPasswordVisible, authSignInShowPassword);
        submitGuard = new SubmitActionGuard(() -> navigator, busy -> {
            authSignInUsername.setDisable(busy);
            authSignInPassword.setDisable(busy);
            authSignInPasswordVisible.setDisable(busy);
            authSignInSubmit.setDisable(busy);
            authSignInSubmit.setText(busy ? "Đang đăng nhập..." : "Đăng nhập");
        });
    }

    @Override
    void enter() {
        showMessage(authSignInFeedback, "");
        showMessage(authSignInSuccess, "");
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        if (input instanceof UserViewInputs.RegisteredUser registered) {
            authSignInUsername.setText(registered.username());
            showMessage(authSignInSuccess, "Đăng ký thành công. Bạn có thể đăng nhập.");
        }
    }

    @FXML
    private void submit() {
        if (submitGuard.isSubmitting()) {
            return;
        }
        var service = UserApplication.getAuthService(navigator);
        if (service.isEmpty()) {
            go(UserViews.CONVERSATIONS);
            return;
        }
        showMessage(authSignInSuccess, "");
        String username = authSignInUsername.getText().trim();
        String password = authSignInPassword.getText();
        if (username.isEmpty() || password.isEmpty()) {
            showMessage(authSignInFeedback, "Nhập tên đăng nhập và mật khẩu.");
            return;
        }
        var auth = service.orElseThrow();
        showMessage(authSignInFeedback, "");
        authSignInPassword.clear();
        submitGuard.submit(() -> auth.login(username, password), response -> {
            if (auth.acceptLogin(response)) {
                go(UserViews.CONVERSATIONS);
            } else {
                showMessage(authSignInFeedback, "Không thể mở phiên người dùng. Vui lòng thử lại.");
            }
        }, failure -> showMessage(authSignInFeedback, failure.message()));
    }

    @FXML
    private void openSignUp() {
        go(UserViews.SIGN_UP);
    }

    @FXML
    private void openForgotPassword() {
        if (UserApplication.getAuthService(navigator).isPresent()) {
            showMessage(authSignInSuccess, "");
            showMessage(authSignInFeedback, "Khôi phục mật khẩu chưa khả dụng.");
            return;
        }
        go(UserViews.FORGOT_PASSWORD);
    }

    @Override
    public void onLeave() {
        submitGuard.cancel();
        authSignInPassword.clear();
    }
}
