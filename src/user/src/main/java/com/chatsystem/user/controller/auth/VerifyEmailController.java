package com.chatsystem.user.controller.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.profile.ProfileData;
import com.chatsystem.common.dto.auth.RegistrationChallengeResponse;
import com.chatsystem.common.dto.auth.VerifyRegistrationResponse;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import java.time.Instant;
import java.util.List;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.util.Duration;

/** Shared six-digit input for REGISTRATION and transition-authorized ACCOUNT_EMAIL. */
public final class VerifyEmailController extends AuthFormController {
    @FXML private TextField authVerifyDigit1, authVerifyDigit2, authVerifyDigit3, authVerifyDigit4, authVerifyDigit5, authVerifyDigit6;
    @FXML private Label maskedEmail, feedback;
    @FXML private Button authVerifySubmit, authVerifyResend, authVerifyCancel, authVerifyChangeEmail;
    private List<TextField> digits;
    private UserViewInputs.RegistrationVerification flow;
    private RegistrationChallengeResponse challenge;
    private LoginResponse accountChallenge;
    private UserViewInputs.ProfileEmailVerification profileFlow;
    private ProfileData previewProfile;
    private SubmitActionGuard guard;
    private final Timeline timer = new Timeline();
    private Instant resendAt;
    private boolean busy, resending, distributing, codeInvalid;
    private int nextFocus = -1;

    @FXML private void initialize() {
        digits = List.of(authVerifyDigit1, authVerifyDigit2, authVerifyDigit3, authVerifyDigit4, authVerifyDigit5, authVerifyDigit6);
        for (int i = 0; i < digits.size(); i++) { configureDigit(i); }
        guard = new SubmitActionGuard(() -> profileFlow == null ? navigator : UserApplication.getAuthService(navigator)
                .flatMap(auth -> auth.sessionStore().sessionToken()).orElse(null), value -> {
            busy = value;
            digits.forEach(field -> field.setDisable(value));
            authVerifyCancel.setDisable(value);
            authVerifyChangeEmail.setDisable(value);
            updateControls();
        });
        timer.getKeyFrames().add(new KeyFrame(Duration.seconds(1), event -> updateControls()));
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    private void configureDigit(int index) {
        TextField field = digits.get(index);
        field.setTextFormatter(new TextFormatter<String>(change -> {
            if (!change.isContentChange() || distributing || change.getText().isEmpty()) { return change; }
            String input = change.getText();
            if (!input.matches("[0-9]+")) { return null; }
            distributing = true;
            int count = Math.min(input.length(), digits.size() - index);
            for (int offset = 1; offset < count; offset++) {
                digits.get(index + offset).setText(input.substring(offset, offset + 1));
            }
            distributing = false;
            nextFocus = Math.min(index + count, digits.size() - 1);
            change.setRange(0, field.getLength());
            change.setText(input.substring(0, 1));
            change.selectRange(1, 1);
            // Replacing a digit with itself does not fire a text-property change.
            if (field.getText().equals(change.getText())) { focusNext(); edited(); }
            return change;
        }));
        field.textProperty().addListener((observable, before, text) -> {
            if (distributing) { return; }
            focusNext();
            edited();
        });
        field.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.BACK_SPACE && field.getText().isEmpty() && index > 0) {
                digits.get(index - 1).clear();
                digits.get(index - 1).requestFocus();
                event.consume();
            }
        });
    }

    private void edited() {
        String code = code();
        setFeedback(!code.isEmpty() && code.length() < 6 ? "Nhập đủ 6 chữ số" : "", false);
        updateControls();
    }

    private void focusNext() {
        if (nextFocus >= 0) {
            var next = digits.get(nextFocus);
            nextFocus = -1;
            next.requestFocus();
            next.selectAll();
        }
    }

    @Override void enter() { setFeedback("", false); }

    @Override public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        flow = null;
        challenge = null;
        accountChallenge = null;
        profileFlow = null;
        previewProfile = null;
        codeInvalid = false;
        if (input instanceof UserViewInputs.ProfileEmailVerification profile) {
            profileFlow = profile;
            maskedEmail.setText(profile.challenge().maskedEmail());
            resendAt = profile.challenge().resendAvailableAt();
        } else if (input instanceof UserViewInputs.RegistrationVerification registration) {
            flow = registration;
            challenge = registration.challenge();
            maskedEmail.setText(challenge.maskedEmail());
            resendAt = challenge.resendAvailableAt();
        } else if (input instanceof UserViewInputs.AuthTransition transition) {
            accountChallenge = transition.response();
            maskedEmail.setText(accountChallenge.maskedEmail());
            resendAt = accountChallenge.resendAvailableAt();
        }
        show(authVerifyChangeEmail, flow != null);
        setFeedback("", false);
        timer.play();
        updateControls();
    }

    /** Offline profile preview only; never grants credentials or calls SMTP. */
    public void setPreviewProfile(ProfileData profile) { previewProfile = profile; }

    @FXML private void verify() {
        if (authVerifySubmit.isDisabled()) { return; }
        resending = false;
        setFeedback("", false);
        var auth = UserApplication.getAuthService(navigator);
        String submitted = code();
        if (profileFlow != null && auth.isEmpty() && previewProfile != null) {
            var completed = profileFlow;
            profileFlow = null;
            completed.onVerified().accept(previewProfile);
        } else if (profileFlow != null && auth.isPresent()) {
            guard.submit(() -> auth.orElseThrow().verifyEmailChange(submitted), profile -> {
                var completed = profileFlow;
                profileFlow = null;
                completed.onVerified().accept(profile);
            }, this::failed);
        } else if (accountChallenge != null && auth.isPresent()) {
            String token = accountChallenge.transitionToken();
            guard.submit(() -> auth.orElseThrow().verifyAccountEmail(token, submitted),
                    ignored -> navigator.reset(UserViews.SIGN_IN, UserViewInputs.SignInNotice.EMAIL_VERIFIED), this::failed);
        } else if (flow != null && auth.isEmpty()) {
            flow.onVerified().accept(new VerifyRegistrationResponse(challenge.registrationId(), "preview-only", challenge.registrationExpiresAt()));
        } else if (flow != null) {
            var id = challenge.registrationId();
            guard.submit(() -> auth.orElseThrow().verifyRegistration(id, submitted), flow.onVerified(), this::failed);
        }
    }

    @FXML private void resend() {
        var auth = UserApplication.getAuthService(navigator);
        if (authVerifyResend.isDisabled() || auth.isEmpty()) { return; }
        resending = true;
        if (profileFlow != null) {
            guard.submit(() -> auth.orElseThrow().resendEmailChange(), response -> {
                maskedEmail.setText(response.maskedEmail());
                resendAt = response.resendAvailableAt();
                resent();
            }, this::failed);
        } else if (flow != null) {
            var id = challenge.registrationId();
            guard.submit(() -> auth.orElseThrow().resendRegistration(id), response -> {
                challenge = response;
                flow.onChallengeChanged().accept(response);
                resendAt = response.resendAvailableAt();
                resent();
            }, this::failed);
        } else if (accountChallenge != null) {
            String token = accountChallenge.transitionToken();
            guard.submit(() -> auth.orElseThrow().resendAccountEmail(token), response -> {
                accountChallenge = response;
                resendAt = response.resendAvailableAt();
                resent();
            }, this::failed);
        }
    }

    private void resent() {
        codeInvalid = false;
        digits.forEach(TextField::clear);
        setFeedback("Đã gửi mã mới. Vui lòng kiểm tra email và dùng mã mới.", true);
        updateControls();
    }

    private void setFeedback(String message, boolean success) {
        if (profileFlow != null) {
            feedback.getStyleClass().removeAll("profile-field-error", "profile-notice");
            feedback.getStyleClass().add(success ? "profile-notice" : "profile-field-error");
        }
        showMessage(feedback, message);
    }

    private void failed(LoadFailure failure) {
        if (profileFlow != null) {
            if (failure.isPermissionOrSessionLoss()) {
                profileFlow = null;
                UserApplication.getAuthService(navigator).ifPresent(auth -> auth.sessionStore().clear());
                navigator.reset(UserViews.SIGN_IN, new UserViewInputs.SignInReason(failure.message()));
                return;
            }
            if (failure.httpStatus() == 409 || failure.httpStatus() == 410) {
                var previous = profileFlow;
                profileFlow = null;
                previous.onFailure().accept(failure.httpStatus() == 409 ? "Không thể sử dụng email này" : "Yêu cầu đã hết hạn");
                return;
            }
        }
        if (failure.errorCode() == ErrorCode.TRANSITION_TOKEN_EXPIRED || failure.errorCode() == ErrorCode.UNAUTHORIZED
                || (failure.errorCode() == ErrorCode.RESOURCE_EXPIRED && failure.message().equals("Yêu cầu đã hết hạn"))) {
            if (flow != null) { navigator.reset(UserViews.SIGN_UP, UserViewInputs.RegistrationStep.EXPIRED); }
            else { navigator.reset(UserViews.SIGN_IN, UserViewInputs.SignInNotice.REQUEST_EXPIRED); }
            return;
        }
        if (failure.errorCode() == ErrorCode.RATE_LIMITED) {
            resendAt = retryAt(failure);
            setFeedback("Chưa thể gửi mã. Vui lòng thử lại sau", false);
        } else if (failure.errorCode() == ErrorCode.RESOURCE_EXPIRED || failure.message().equals("Mã không còn hiệu lực")) {
            codeInvalid = true;
            setFeedback(failure.message(), false);
        } else {
            setFeedback(failure.httpStatus() == 0 || failure.httpStatus() >= 500
                    ? "Đã có lỗi xảy ra. Vui lòng thử lại" : failure.message(), false);
        }
        updateControls();
    }

    @FXML private void changeEmail() { if (!busy && flow != null) { flow.changeEmail().run(); } }

    @FXML private void cancel() {
        if (busy) { return; }
        if (profileFlow != null) {
            resending = false;
            var auth = UserApplication.getAuthService(navigator);
            if (auth.isEmpty()) {
                var previous = profileFlow;
                profileFlow = null;
                previous.onCancel().run();
                return;
            }
            guard.submit(() -> auth.orElseThrow().cancelEmailChange(), ignored -> {
                var previous = profileFlow;
                profileFlow = null;
                previous.onCancel().run();
            }, this::failed);
            return;
        }
        if (flow == null) { go(UserViews.SIGN_IN); return; }
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) { flow.cancel().run(); return; }
        resending = false;
        var id = challenge.registrationId();
        guard.submit(() -> auth.orElseThrow().cancelRegistration(id), ignored -> flow.cancel().run(),
                failure -> showMessage(feedback, "Chưa hủy được yêu cầu trên máy chủ. Vui lòng thử lại."));
    }

    private String code() { return digits.stream().map(TextField::getText).collect(java.util.stream.Collectors.joining()); }

    private void updateControls() {
        authVerifySubmit.setDisable(busy || codeInvalid || (flow == null && accountChallenge == null && profileFlow == null) || !code().matches("[0-9]{6}"));
        authVerifySubmit.setText(busy && !resending ? "Đang xác minh" : "Xác minh");
        long seconds = secondsUntil(resendAt);
        authVerifyResend.setDisable(busy || seconds > 0 || (flow == null && accountChallenge == null && profileFlow == null)
                || UserApplication.getAuthService(navigator).isEmpty());
        authVerifyResend.setText(busy && resending ? "Đang gửi..." : seconds > 0
                ? profileFlow != null ? "Gửi lại sau " + seconds + " giây" : "Gửi lại mã (" + seconds + "s)" : "Gửi lại mã");
    }

    @Override public void onClose() {
        if (profileFlow != null) {
            profileFlow = null;
            UserApplication.getAuthService(navigator).ifPresent(auth -> auth.cancelEmailChange().exceptionally(failure -> null));
        }
        var id = flow == null || challenge == null ? null : challenge.registrationId();
        flow = null;
        challenge = null;
        accountChallenge = null;
        onLeave();
        if (id != null) {
            UserApplication.getAuthService(navigator).ifPresent(auth -> auth.cancelRegistration(id).exceptionally(failure -> null));
        }
    }

    @Override public void onLeave() {
        guard.cancel();
        timer.stop();
        digits.forEach(TextField::clear);
    }
}
