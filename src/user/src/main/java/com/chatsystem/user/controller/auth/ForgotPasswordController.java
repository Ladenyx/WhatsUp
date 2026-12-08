package com.chatsystem.user.controller.auth;

import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.desktop.navigation.*;
import java.time.Instant;
import javafx.animation.*;
import javafx.util.Duration;
import javafx.scene.control.TextField;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

public final class ForgotPasswordController extends AuthFormController {
    private enum Step { USERNAME, EMAIL, CHECK_EMAIL }
    @FXML private Label stepTitle, stepHelp, authForgotMaskedEmail, stepCounter;
    @FXML private Label authForgotUsernameError, authForgotEmailError, formError;
    @FXML private HBox stepProgress;
    @FXML private VBox usernameStep, emailStep, checkEmailStep;
    @FXML private Button authForgotContinue, authForgotResend, authForgotCancel;
    @FXML private TextField authForgotUsername, authForgotEmail;
    private Step step;
    private SubmitActionGuard guard;
    private final Timeline timer = new Timeline();
    private Instant resendAt;
    private boolean busy;

    @FXML private void initialize() {
        guard = new SubmitActionGuard(() -> navigator, value -> {
            busy = value;
            authForgotUsername.setDisable(value);
            authForgotEmail.setDisable(value);
            authForgotCancel.setDisable(value);
            updateControls();
        });
        authForgotUsername.textProperty().addListener((obs, old, value) -> showMessage(authForgotUsernameError, ""));
        authForgotEmail.textProperty().addListener((obs, old, value) -> showMessage(authForgotEmailError, ""));
        timer.getKeyFrames().add(new KeyFrame(Duration.seconds(1), event -> updateControls()));
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    @Override void enter() {
        step = Step.USERNAME;
        resendAt = null;
        authForgotUsername.clear();
        authForgotEmail.clear();
        showMessage(formError, "");
        showMessage(authForgotUsernameError, "");
        showMessage(authForgotEmailError, "");
        render();
        timer.play();
    }

    @Override public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        if (input instanceof UserViewInputs.ForgotUsername hint) { authForgotUsername.setText(hint.username()); }
    }

    @FXML private void submit() {
        if (busy) { return; }
        if (step == Step.USERNAME) {
            String value = authForgotUsername.getText().strip();
            String error = value.isEmpty() ? "Nhập tên đăng nhập" : AccountInputErrors.username(value);
            showMessage(authForgotUsernameError, error);
            if (!error.isEmpty()) { return; }
            step = Step.EMAIL;
            render();
            return;
        }
        if (step == Step.EMAIL) { send(); return; }
        navigator.reset(UserViews.FORCE_CHANGE_PASSWORD, new UserViewInputs.ForgotUsername(authForgotUsername.getText().strip()));
    }

    @FXML private void resend() { if (!authForgotResend.isDisabled()) { send(); } }

    private void send() {
        if (busy || secondsUntil(resendAt) > 0) { return; }
        String email = authForgotEmail.getText().strip();
        String error = AccountInputErrors.email(email).isEmpty() ? "" : "Nhập email hợp lệ";
        showMessage(authForgotEmailError, error);
        if (!error.isEmpty()) { return; }
        showMessage(formError, "");
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) { accepted(); return; }
        String username = authForgotUsername.getText().strip();
        guard.submit(() -> auth.orElseThrow().requestPasswordReset(username, email), ignored -> accepted(), this::failed);
    }

    private void accepted() {
        step = Step.CHECK_EMAIL;
        resendAt = Instant.now().plusSeconds(60);
        showMessage(formError, "");
        render();
    }

    private void failed(LoadFailure failure) {
        if (failure.httpStatus() == 429) {
            resendAt = retryAt(failure);
            showMessage(formError, "Thử lại sau " + secondsUntil(resendAt) + " giây.");
        } else { showMessage(formError, failure.httpStatus() == 0 || failure.httpStatus() >= 500 ? "Có lỗi xảy ra. Vui lòng thử lại." : failure.message()); }
        updateControls();
    }

    @FXML private void cancel() { if (!busy) { go(UserViews.SIGN_IN); } }

    private void render() {
        show(usernameStep, step == Step.USERNAME);
        show(emailStep, step == Step.EMAIL);
        show(checkEmailStep, step == Step.CHECK_EMAIL);
        updateProgress(stepCounter, stepProgress, step.ordinal() + 1, Step.values().length);
        boolean mock = UserApplication.getAuthService(navigator).isEmpty();
        show(authForgotMaskedEmail, mock && step == Step.EMAIL);
        authForgotMaskedEmail.setText(mock ? "Email liên kết: a***@example.test" : "");
        stepTitle.setText(switch (step) {
            case USERNAME -> "Nhập tên đăng nhập";
            case EMAIL -> "Xác nhận email";
            case CHECK_EMAIL -> "Kiểm tra email";
        });
        stepHelp.setText("Nếu thông tin khớp, bạn sẽ nhận được email hướng dẫn. Kiểm tra hộp thư và thư rác, sau đó chọn Tiếp tục.");
        updateControls();
    }

    private void updateControls() {
        long seconds = secondsUntil(resendAt);
        authForgotContinue.setDisable(busy || (step == Step.EMAIL && seconds > 0));
        authForgotContinue.setText(busy ? "Đang gửi..." : step == Step.EMAIL ? "Gửi mật khẩu tạm" : "Tiếp tục");
        authForgotResend.setDisable(busy || seconds > 0 || step != Step.CHECK_EMAIL || UserApplication.getAuthService(navigator).isEmpty());
        authForgotResend.setText(seconds > 0 ? String.format("Gửi lại sau %02d:%02d", seconds / 60, seconds % 60) : "Gửi lại");
        if (!busy && seconds > 0 && step == Step.EMAIL) { showMessage(formError, "Thử lại sau " + seconds + " giây."); }
    }

    @Override public void onLeave() { guard.cancel(); timer.stop(); }
}
