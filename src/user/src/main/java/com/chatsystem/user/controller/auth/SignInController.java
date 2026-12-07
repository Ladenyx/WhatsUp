package com.chatsystem.user.controller.auth;

import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.service.UserChatService;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;

/** Minimal real login integration; registration/profile flows remain in the authentication slice. */
public final class SignInController extends AuthFormController {
    @FXML private TextField authSignInUsername;
    @FXML private PasswordField authSignInPassword;
    @FXML private TextField authSignInPasswordVisible;
    @FXML private Button authSignInShowPassword;
    @FXML private Button authSignInSubmit;
    @FXML private Label authSignInFeedback;
    private boolean active;
    private UserChatService attempt;

    @FXML private void initialize() { bridge(authSignInPassword, authSignInPasswordVisible, authSignInShowPassword); }
    @Override void enter() {
        active = true;
        navigator.getRoot().getProperties().remove(SIGN_UP_STEP);
        navigator.getRoot().getProperties().remove(SIGN_UP_EMAIL);
    }
    @FXML private void submit() {
        if (!UserApplication.isLiveMode()) { go(UserViews.CONVERSATIONS); return; }
        if (authSignInSubmit.isDisabled()) return;
        if (authSignInUsername.getText().isBlank() || authSignInPassword.getText().isEmpty()) {
            feedback("Nhập tên đăng nhập và mật khẩu."); return;
        }
        authSignInSubmit.setDisable(true);
        show(authSignInFeedback,false);
        attempt = UserApplication.newChatSession();
        var current = attempt;
        current.login(authSignInUsername.getText().strip(),authSignInPassword.getText())
                .whenComplete((value,error) -> Platform.runLater(() -> {
                    if (!active || attempt != current) { current.close(); return; }
                    authSignInSubmit.setDisable(false);
                    if (error != null) {
                        current.close();
                        Throwable cause=error.getCause()==null ? error : error.getCause();
                        feedback(cause.getMessage());
                        return;
                    }
                    attempt = null;
                    go(UserViews.CONVERSATIONS);
                }));
    }
    private void feedback(String message) {
        authSignInFeedback.setText(message==null ? "Không thể đăng nhập." : message);
        show(authSignInFeedback,true);
    }
    @FXML private void openSignUp() { go(UserViews.SIGN_UP); }
    @FXML private void openForgotPassword() { go(UserViews.FORGOT_PASSWORD); }
    @Override public void onLeave() {
        active=false;
        authSignInPassword.clear();
        if (attempt!=null) { attempt.close(); attempt=null; }
    }
}
