package com.chatsystem.user.controller.auth;

import com.chatsystem.common.domain.AccountInputErrors;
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
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

public final class ForceChangePasswordController extends AuthFormController {
    @FXML private Label forceTitle, stepTitle, stepHelp, stepCounter, formError;
    @FXML private Label authNewPasswordError, authConfirmNewPasswordError;
    @FXML private Label ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol;
    @FXML private HBox stepProgress;
    @FXML private VBox temporaryStep, passwordStep;
    @FXML private PasswordField authTemporaryPassword, authNewPassword, authConfirmNewPassword;
    @FXML private TextField visibleTemporaryPassword, visibleNewPassword, visibleConfirmation;
    @FXML private Button showTemporaryPassword, showNewPassword, showConfirmation, authForceContinue, authForceCancel;
    private boolean passwordStepVisible;
    private UserViewInputs.AuthTransition transition;
    private SubmitActionGuard guard;

    @FXML private void initialize() {
        bridge(authTemporaryPassword, visibleTemporaryPassword, showTemporaryPassword);
        bridge(authNewPassword, visibleNewPassword, showNewPassword);
        bridge(authConfirmNewPassword, visibleConfirmation, showConfirmation);
        authNewPassword.textProperty().addListener((observable, before, text) -> validatePasswords());
        authConfirmNewPassword.textProperty().addListener((observable, before, text) -> validatePasswords());
        passwordRules("", ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol);
        guard = new SubmitActionGuard(() -> navigator, busy -> {
            temporaryStep.setDisable(busy);
            passwordStep.setDisable(busy);
            authForceCancel.setDisable(busy);
            authForceContinue.setDisable(busy);
            authForceContinue.setText(busy ? "Đang lưu..." : passwordStepVisible ? "Lưu mật khẩu" : "Xác nhận");
        });
    }

    @Override void enter() {
        transition = null;
        passwordStepVisible = false;
        showMessage(formError, "");
        render();
    }

    @Override public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        if (input instanceof UserViewInputs.AuthTransition authTransition) {
            transition = authTransition;
            passwordStepVisible = true;
            render();
        }
    }

    private boolean validatePasswords() {
        String password = authNewPassword.getText();
        passwordRules(password, ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol);
        showMessage(authNewPasswordError, password.isEmpty() ? "Nhập mật khẩu mới" : AccountInputErrors.password(password));
        String confirm = authConfirmNewPassword.getText();
        showMessage(authConfirmNewPasswordError, confirm.isEmpty() ? "Nhập lại mật khẩu" : password.equals(confirm) ? "" : "Mật khẩu chưa khớp");
        return authNewPasswordError.getText().isEmpty() && authConfirmNewPasswordError.getText().isEmpty();
    }

    @FXML private void submit() {
        if (guard.isSubmitting()) { return; }
        if (!passwordStepVisible) {
            if (UserApplication.getAuthService(navigator).isPresent()) {
                showMessage(formError, "Hãy đăng nhập bằng mật khẩu tạm để tiếp tục.");
                return;
            }
            authTemporaryPassword.clear();
            passwordStepVisible = true;
            render();
            return;
        }
        if (!validatePasswords()) {
            (authNewPasswordError.getText().isEmpty() ? authConfirmNewPassword : authNewPassword).requestFocus();
            return;
        }
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) { finished(); return; }
        if (transition == null) { showMessage(formError, "Yêu cầu đã hết hạn"); return; }
        String password = authNewPassword.getText();
        showMessage(formError, "");
        String token = transition.response().transitionToken();
        guard.submit(() -> auth.orElseThrow().forcePasswordChange(token, password), ignored -> finished(), failure -> {
            showMessage(formError, failure.httpStatus() == 0 || failure.httpStatus() >= 500
                    ? "Chưa xác nhận được kết quả" : failure.message());
        });
    }

    private void finished() { navigator.reset(UserViews.SIGN_IN, UserViewInputs.SignInNotice.PASSWORD_CHANGED); }
    @FXML private void cancel() { if (!guard.isSubmitting()) { go(UserViews.SIGN_IN); } }

    private void render() {
        show(temporaryStep, !passwordStepVisible);
        show(passwordStep, passwordStepVisible);
        updateProgress(stepCounter, stepProgress, passwordStepVisible ? 2 : 1, 2);
        forceTitle.setText(passwordStepVisible ? "Đặt mật khẩu mới" : "Xác nhận mật khẩu tạm");
        stepTitle.setText(passwordStepVisible ? "Mật khẩu mới" : "Mật khẩu tạm");
        stepHelp.setText(passwordStepVisible ? "Chọn mật khẩu mới để hoàn tất luồng khôi phục" : "Nhập mật khẩu tạm để tiếp tục đặt mật khẩu mới");
        authForceContinue.setText(passwordStepVisible ? "Lưu mật khẩu" : "Xác nhận");
    }

    @Override public void onLeave() {
        guard.cancel();
        transition = null;
        authTemporaryPassword.clear();
        authNewPassword.clear();
        authConfirmNewPassword.clear();
    }
}
