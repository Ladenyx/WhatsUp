package com.chatsystem.user.controller.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.auth.CompleteRegistrationRequest;
import com.chatsystem.common.dto.auth.CreateRegistrationRequest;
import com.chatsystem.common.dto.auth.RegistrationChallengeResponse;
import com.chatsystem.common.dto.auth.VerifyRegistrationResponse;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.client.ApiClientException;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.UUID;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

public final class SignUpController extends AuthFormController {
    private static final DateTimeFormatter BIRTH_DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private enum Step { USERNAME, PASSWORD, EMAIL, PROFILE }
    @FXML private Label stepTitle, stepHelp, stepCounter, formError;
    @FXML private Label ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol;
    @FXML private Label authSignUpUsernameError, authSignUpPasswordError, authSignUpPasswordConfirmError;
    @FXML private Label authSignUpEmailError, emailWait, authSignUpFullNameError, authSignUpAddressError, authSignUpBirthDateError;
    @FXML private HBox stepProgress;
    @FXML private VBox usernameStep, passwordStep, emailStep, profileStep;
    @FXML private PasswordField authSignUpPassword, authSignUpPasswordConfirm;
    @FXML private TextField visiblePassword, visibleConfirmation, authSignUpUsername, authSignUpEmail;
    @FXML private TextField authSignUpFullName, address, dateOfBirth;
    @FXML private Button showPassword, showConfirmation, clearGenderButton, authSignUpContinue, backButton, authSignUpCancel;
    @FXML private ToggleGroup gender;
    private Step step = Step.USERNAME;
    private SubmitActionGuard submitGuard;
    private RegistrationChallengeResponse challenge;
    private VerifyRegistrationResponse verification;
    private String challengeEmail, availableUsername;
    private boolean retainPasswords, active, busy, registrationConflicted;
    private long usernameVersion;
    private Instant retryAfter;
    private final Timeline timer = new Timeline();
    private final PauseTransition usernameDelay = new PauseTransition(Duration.millis(350));

    @FXML private void initialize() {
        bridge(authSignUpPassword, visiblePassword, showPassword);
        bridge(authSignUpPasswordConfirm, visibleConfirmation, showConfirmation);
        authSignUpUsername.textProperty().addListener((observable, before, text) -> {
            usernameVersion++;
            availableUsername = null;
            showMessage(authSignUpUsernameError, AccountInputErrors.username(text));
            usernameDelay.stop();
            if (active && AccountInputErrors.username(text).isEmpty()) { usernameDelay.playFromStart(); }
        });
        usernameDelay.setOnFinished(event -> checkUsernameInBackground());
        authSignUpPassword.textProperty().addListener((observable, before, text) -> validatePasswords());
        authSignUpPasswordConfirm.textProperty().addListener((observable, before, text) -> validatePasswords());
        authSignUpEmail.textProperty().addListener((observable, before, text) -> {
            showMessage(authSignUpEmailError, AccountInputErrors.email(text));
            retryAfter = null;
            updateEmailWait();
        });
        authSignUpFullName.textProperty().addListener((observable, before, text) -> showMessage(authSignUpFullNameError, AccountInputErrors.fullName(text)));
        address.textProperty().addListener((observable, before, text) -> showMessage(authSignUpAddressError, AccountInputErrors.address(text)));
        dateOfBirth.textProperty().addListener((observable, before, text) -> showMessage(authSignUpBirthDateError, birthError()));
        clearGenderButton.visibleProperty().bind(gender.selectedToggleProperty().isNotNull());
        clearGenderButton.managedProperty().bind(clearGenderButton.visibleProperty());
        submitGuard = new SubmitActionGuard(() -> navigator, value -> {
            busy = value;
            backButton.setDisable(value);
            authSignUpCancel.setDisable(value);
            profileStep.setDisable(value);
            usernameStep.setDisable(value);
            passwordStep.setDisable(value);
            emailStep.setDisable(value);
            updateEmailWait();
        });
        timer.getKeyFrames().add(new KeyFrame(Duration.seconds(1), event -> updateEmailWait()));
        timer.setCycleCount(Timeline.INDEFINITE);
        passwordRules("", ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol);
    }

    @Override void enter() {
        active = true;
        showMessage(formError, "");
        timer.play();
        render();
    }

    @Override public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        onEnter(navigator, view);
        if (input == UserViewInputs.RegistrationStep.EXPIRED) { showMessage(formError, "Yêu cầu đã hết hạn"); }
        if (input == UserViewInputs.RegistrationStep.EMAIL) { step = Step.EMAIL; }
        if (input == UserViewInputs.RegistrationStep.PROFILE) { step = Step.PROFILE; }
        render();
    }

    @FXML private void submit() {
        if (busy) { return; }
        showMessage(formError, "");
        switch (step) {
            case USERNAME -> submitUsername();
            case PASSWORD -> {
                validatePasswords();
                if (focusErrors(authSignUpPasswordError, authSignUpPasswordConfirmError)) { return; }
                step = Step.EMAIL;
                render();
            }
            case EMAIL -> startVerification();
            case PROFILE -> complete();
        }
    }

    private void submitUsername() {
        String username = authSignUpUsername.getText().strip();
        showMessage(authSignUpUsernameError, AccountInputErrors.username(username));
        if (focusErrors(authSignUpUsernameError)) { return; }
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty() || username.equals(availableUsername)) { step = Step.PASSWORD; render(); return; }
        usernameDelay.stop();
        long version = ++usernameVersion;
        submitGuard.submit(() -> auth.orElseThrow().usernameAvailability(username), result -> {
            if (!isCurrentUsername(username, version)) { return; }
            if (!result.available()) { showMessage(authSignUpUsernameError, "Tên đăng nhập đã được đăng ký."); return; }
            availableUsername = username;
            step = Step.PASSWORD;
            render();
        }, failure -> {
            if (isCurrentUsername(username, version)) {
                showMessage(authSignUpUsernameError, "Chưa kiểm tra được tên đăng nhập. Kiểm tra kết nối rồi thử lại.");
            }
        });
    }

    private void checkUsernameInBackground() {
        if (!active || step != Step.USERNAME || busy) { return; }
        String username = authSignUpUsername.getText().strip();
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) { return; }
        long version = ++usernameVersion;
        auth.orElseThrow().usernameAvailability(username).whenComplete((result, error) -> Platform.runLater(() -> {
            if (!isCurrentUsername(username, version)) { return; }
            availableUsername = error == null && result.available() ? username : null;
            showMessage(authSignUpUsernameError, error != null ? "Chưa kiểm tra được tên đăng nhập. Kiểm tra kết nối rồi thử lại."
                    : result.available() ? "" : "Tên đăng nhập đã được đăng ký.");
        }));
    }

    private boolean isCurrentUsername(String username, long version) {
        return active && step == Step.USERNAME && usernameVersion == version && username.equals(authSignUpUsername.getText().strip());
    }

    private void validatePasswords() {
        String password = authSignUpPassword.getText();
        passwordRules(password, ruleLength, ruleUpper, ruleLower, ruleDigit, ruleSymbol);
        showMessage(authSignUpPasswordError, AccountInputErrors.password(password));
        String confirm = authSignUpPasswordConfirm.getText();
        showMessage(authSignUpPasswordConfirmError, confirm.isEmpty() ? "Vui lòng nhập lại mật khẩu."
                : password.equals(confirm) ? "" : "Mật khẩu nhập lại chưa khớp.");
    }

    private void startVerification() {
        String email = authSignUpEmail.getText().strip();
        showMessage(authSignUpEmailError, AccountInputErrors.email(email));
        if (focusErrors(authSignUpEmailError) || secondsUntil(emailAvailableAt()) > 0) { return; }
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) {
            Instant now = Instant.now();
            challenge = new RegistrationChallengeResponse(challenge == null ? UUID.randomUUID() : challenge.registrationId(), mask(email),
                    challenge == null ? now.plusSeconds(1800) : challenge.registrationExpiresAt(),
                    challenge == null || now.plusSeconds(600).isBefore(challenge.registrationExpiresAt()) ? now.plusSeconds(600) : challenge.registrationExpiresAt(), now.plusSeconds(60));
            challengeEmail = email;
            showVerification();
            return;
        }
        var request = new CreateRegistrationRequest(authSignUpUsername.getText().strip(), email, authSignUpPassword.getText());
        var id = challenge == null ? null : challenge.registrationId();
        submitGuard.submit(() -> id == null ? auth.orElseThrow().createRegistration(request)
                : auth.orElseThrow().changeRegistrationEmail(id, email), response -> {
            challenge = response;
            challengeEmail = email;
            retryAfter = null;
            showVerification();
        }, this::failed);
    }

    private void showVerification() {
        retainPasswords = true;
        navigator.replace(UserViews.VERIFY_EMAIL, new UserViewInputs.RegistrationVerification(challenge, response -> {
            verification = response;
            navigator.replace(UserViews.SIGN_UP, UserViewInputs.RegistrationStep.PROFILE);
        }, () -> navigator.replace(UserViews.SIGN_UP, UserViewInputs.RegistrationStep.EMAIL), this::cancelled,
                response -> challenge = response));
    }

    private void complete() {
        showMessage(authSignUpFullNameError, AccountInputErrors.fullName(authSignUpFullName.getText()));
        showMessage(authSignUpAddressError, AccountInputErrors.address(address.getText()));
        showMessage(authSignUpBirthDateError, birthError());
        if (focusErrors(authSignUpFullNameError, authSignUpAddressError, authSignUpBirthDateError)) { return; }
        if (verification == null) { showMessage(formError, "Cần xác minh email trước khi hoàn tất đăng ký."); return; }
        var auth = UserApplication.getAuthService(navigator);
        if (auth.isEmpty()) { finish(); return; }
        LocalDate birth = dateOfBirth.getText().isBlank() ? null : LocalDate.parse(dateOfBirth.getText().strip(), BIRTH_DATE_FORMAT);
        Gender selected = gender.getSelectedToggle() instanceof RadioButton option ? Gender.fromDatabaseValue(option.getText()) : null;
        var request = new CompleteRegistrationRequest(verification.completionToken(), authSignUpFullName.getText().strip(),
                address.getText().isBlank() ? null : address.getText().strip(), birth, selected);
        var id = challenge.registrationId();
        submitGuard.submit(() -> auth.orElseThrow().completeRegistration(id, request), ignored -> finish(), this::failed);
    }

    private String birthError() {
        if (dateOfBirth.getText().isBlank()) { return ""; }
        try {
            LocalDate value = LocalDate.parse(dateOfBirth.getText().strip(), BIRTH_DATE_FORMAT);
            if (value.getYear() < 1) { return "Ngày sinh không hợp lệ."; }
            return value.isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))) ? "Ngày sinh không được ở tương lai." : "";
        } catch (DateTimeException invalid) { return "Ngày sinh không hợp lệ."; }
    }

    private static boolean focusErrors(Label... labels) {
        for (Label label : labels) {
            if (!label.getText().isEmpty()) {
                if (label.getLabelFor() != null) { label.getLabelFor().requestFocus(); }
                return true;
            }
        }
        return false;
    }

    private void failed(LoadFailure failure) {
        if (failure.errorCode() == ErrorCode.RESOURCE_EXPIRED) {
            challenge = null;
            verification = null;
            step = Step.USERNAME;
            clearPasswords();
            render();
        }
        if (failure.errorCode() == ErrorCode.RATE_LIMITED) { retryAfter = retryAt(failure); updateEmailWait(); }
        if (failure.cause() instanceof ApiClientException error && error.apiError().isPresent()) {
            for (var detail : error.apiError().orElseThrow().details()) {
                Label label = switch (detail.field()) {
                    case "username" -> { step = Step.USERNAME; yield authSignUpUsernameError; }
                    case "password" -> { step = Step.PASSWORD; yield authSignUpPasswordError; }
                    case "email" -> { step = Step.EMAIL; yield authSignUpEmailError; }
                    case "fullName" -> authSignUpFullNameError;
                    case "address" -> authSignUpAddressError;
                    case "dateOfBirth" -> authSignUpBirthDateError;
                    default -> formError;
                };
                showMessage(label, detail.message());
            }
            render();
        }
        registrationConflicted = verification != null && failure.errorCode() == ErrorCode.CONFLICT;
        if (registrationConflicted) { render(); }
        showMessage(formError, registrationConflicted
                ? "Thông tin đăng ký không còn sử dụng được. Hủy đăng ký để đăng nhập hoặc bắt đầu lại." : failure.message());
    }

    private void finish() {
        String username = authSignUpUsername.getText().strip();
        challenge = null;
        verification = null;
        clearPasswords();
        navigator.reset(UserViews.SIGN_IN, new UserViewInputs.RegisteredUser(username));
    }

    @FXML private void back() {
        if (busy) { return; }
        switch (step) {
            case USERNAME, PROFILE -> { cancel(); return; }
            case PASSWORD -> step = Step.USERNAME;
            case EMAIL -> { if (challenge != null) { cancel(); return; } step = Step.PASSWORD; }
        }
        showMessage(formError, "");
        render();
    }

    @FXML private void cancel() {
        if (busy) { return; }
        var auth = UserApplication.getAuthService(navigator);
        if (challenge != null && auth.isPresent()) {
            var id = challenge.registrationId();
            submitGuard.submit(() -> auth.orElseThrow().cancelRegistration(id), ignored -> cancelled(),
                    failure -> showMessage(formError, "Chưa hủy được yêu cầu trên máy chủ. Vui lòng thử lại."));
            return;
        }
        cancelled();
    }

    private void cancelled() { challenge = null; verification = null; clearPasswords(); go(UserViews.SIGN_IN); }
    @FXML private void clearGender() { gender.selectToggle(null); }

    private void render() {
        show(usernameStep, step == Step.USERNAME);
        show(passwordStep, step == Step.PASSWORD);
        show(emailStep, step == Step.EMAIL);
        show(stepHelp, step == Step.EMAIL);
        show(profileStep, step == Step.PROFILE);
        show(backButton, step != Step.USERNAME || registrationConflicted);
        backButton.setText(challenge == null ? "Quay lại" : "Hủy đăng ký");
        updateProgress(stepCounter, stepProgress, step.ordinal() + 1, Step.values().length);
        stepTitle.setText(switch (step) {
            case USERNAME -> "Tạo tên đăng nhập";
            case PASSWORD -> "Tạo mật khẩu";
            case EMAIL -> "Nhập email";
            case PROFILE -> "Thông tin cá nhân";
        });
        stepHelp.setText("Mã xác minh 6 chữ số sẽ được gửi tới email này.");
        updateEmailWait();
    }

    private Instant emailAvailableAt() {
        Instant deadline = retryAfter;
        if (challenge != null) {
            boolean changed = !authSignUpEmail.getText().strip().equalsIgnoreCase(challengeEmail);
            Instant issuedWait = challenge.resendAvailableAt().minusSeconds(changed ? 30 : 0);
            if (deadline == null || issuedWait.isAfter(deadline)) { deadline = issuedWait; }
        }
        return deadline;
    }

    private void updateEmailWait() {
        long seconds = step == Step.EMAIL ? secondsUntil(emailAvailableAt()) : 0;
        showMessage(emailWait, seconds > 0 ? "Có thể gửi mã sau " + seconds + " giây." : "");
        authSignUpContinue.setDisable(busy || seconds > 0 || registrationConflicted);
        authSignUpContinue.setText(busy ? "Đang xử lý..." : step == Step.PROFILE ? "Hoàn tất đăng ký"
                : step == Step.EMAIL ? "Gửi mã xác minh" : "Tiếp tục");
    }

    private void clearPasswords() { authSignUpPassword.clear(); authSignUpPasswordConfirm.clear(); }
    private static String mask(String email) { return email.substring(0, 1) + "***" + email.substring(email.indexOf('@')); }

    @Override public void onClose() {
        var id = challenge == null ? null : challenge.registrationId();
        challenge = null;
        verification = null;
        onLeave();
        if (id != null) {
            // Best effort on application exit: no UI success claim if delivery is uncertain.
            UserApplication.getAuthService(navigator).ifPresent(auth -> auth.cancelRegistration(id).exceptionally(failure -> null));
        }
    }

    @Override public void onLeave() {
        active = false;
        usernameVersion++;
        usernameDelay.stop();
        timer.stop();
        submitGuard.cancel();
        // Ordinary navigation/history never cancels; only explicit cancel or window disposal requests DELETE.
        if (!retainPasswords) { clearPasswords(); }
        retainPasswords = false;
    }
}
