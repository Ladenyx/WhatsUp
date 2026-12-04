package com.chatsystem.user.controller.auth;

import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.auth.RegistrationRequest;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.service.UserAuthService;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.converter.LocalDateStringConverter;

public final class SignUpController extends AuthFormController {
    private static final DateTimeFormatter BIRTH_DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    private enum Step { USERNAME, PASSWORD, EMAIL, PROFILE }

    @FXML private Label stepTitle, stepHelp, stepCounter, formError;
    @FXML private HBox stepProgress;
    @FXML private VBox usernameStep, passwordStep, emailStep, profileStep;
    @FXML private PasswordField authSignUpPassword, authSignUpPasswordConfirm;
    @FXML private TextField visiblePassword, visibleConfirmation, authSignUpUsername, authSignUpEmail;
    @FXML private TextField authSignUpFullName, address;
    @FXML private DatePicker dateOfBirth;
    @FXML private Button showPassword, showConfirmation, clearGenderButton, authSignUpContinue, backButton;
    @FXML private ToggleGroup gender;
    private Step step;
    private SubmitActionGuard submitGuard;

    @FXML
    private void initialize() {
        bridge(authSignUpPassword, visiblePassword, showPassword);
        bridge(authSignUpPasswordConfirm, visibleConfirmation, showConfirmation);
        dateOfBirth.setConverter(new LocalDateStringConverter(BIRTH_DATE_FORMAT, BIRTH_DATE_FORMAT));
        clearGenderButton.visibleProperty().bind(gender.selectedToggleProperty().isNotNull());
        clearGenderButton.managedProperty().bind(clearGenderButton.visibleProperty());
        submitGuard = new SubmitActionGuard(() -> navigator, busy -> {
            authSignUpContinue.setDisable(busy);
            backButton.setDisable(busy);
            profileStep.setDisable(busy);
            authSignUpContinue.setText(busy ? "Đang đăng ký..." : "Hoàn tất đăng ký");
        });
    }

    @Override
    void enter() {
        step = Step.USERNAME;
        showMessage(formError, "");
        render();
    }

    @FXML
    private void submit() {
        if (submitGuard.isSubmitting()) {
            return;
        }
        showMessage(formError, "");
        var service = UserApplication.getAuthService(navigator);
        if (service.isPresent()) {
            String error = requiredInputError();
            if (!error.isEmpty()) {
                showMessage(formError, error);
                return;
            }
        }
        switch (step) {
            case USERNAME -> step = Step.PASSWORD;
            case PASSWORD -> step = Step.EMAIL;
            case EMAIL -> step = Step.PROFILE;
            case PROFILE -> {
                service.ifPresentOrElse(this::register, () -> go(UserViews.SIGN_IN));
                return;
            }
        }
        render();
    }

    @FXML
    private void back() {
        if (submitGuard.isSubmitting()) {
            return;
        }
        switch (step) {
            case USERNAME -> {
                cancel();
                return;
            }
            case PASSWORD -> step = Step.USERNAME;
            case EMAIL -> step = Step.PASSWORD;
            case PROFILE -> step = Step.EMAIL;
        }
        showMessage(formError, "");
        render();
    }

    @FXML
    private void cancel() {
        go(UserViews.SIGN_IN);
    }

    @FXML
    private void clearGender() {
        gender.selectToggle(null);
    }

    private String requiredInputError() {
        return switch (step) {
            case USERNAME -> authSignUpUsername.getText().isBlank() ? "Nhập tên đăng nhập." : "";
            case PASSWORD -> passwordError();
            case EMAIL -> authSignUpEmail.getText().isBlank() ? "Nhập địa chỉ email." : "";
            case PROFILE -> authSignUpFullName.getText().isBlank() ? "Nhập họ tên." : "";
        };
    }

    private String passwordError() {
        String password = authSignUpPassword.getText();
        if (password.isEmpty()) {
            return "Nhập mật khẩu.";
        }
        return password.equals(authSignUpPasswordConfirm.getText()) ? "" : "Mật khẩu xác nhận không khớp.";
    }

    private void register(UserAuthService service) {
        try {
            dateOfBirth.commitValue();
        } catch (DateTimeParseException invalidDate) {
            showMessage(formError, "Ngày sinh không hợp lệ.");
            return;
        }
        String username = authSignUpUsername.getText().trim();
        Gender selectedGender = gender.getSelectedToggle() instanceof RadioButton option
                ? Gender.fromDatabaseValue(option.getText()) : null;
        var request = new RegistrationRequest(username, authSignUpPassword.getText(), authSignUpEmail.getText().trim(),
                authSignUpFullName.getText().strip(), address.getText().strip(), dateOfBirth.getValue(), selectedGender);
        submitGuard.submit(() -> service.register(request),
                ignored -> navigator.reset(UserViews.SIGN_IN, new UserViewInputs.RegisteredUser(username)),
                failure -> showMessage(formError, failure.message()));
    }

    private void render() {
        show(usernameStep, step == Step.USERNAME);
        show(passwordStep, step == Step.PASSWORD);
        show(emailStep, step == Step.EMAIL);
        show(stepHelp, step == Step.EMAIL);
        show(profileStep, step == Step.PROFILE);
        show(backButton, step != Step.USERNAME);
        updateProgress(stepCounter, stepProgress, step.ordinal() + 1, Step.values().length);
        switch (step) {
            case USERNAME -> {
                stepTitle.setText("Tạo tên đăng nhập");
                stepHelp.setText("Chọn tên đăng nhập để bắt đầu tạo tài khoản");
                authSignUpContinue.setText("Tiếp tục");
            }
            case PASSWORD -> {
                stepTitle.setText("Tạo mật khẩu");
                stepHelp.setText("Tạo mật khẩu đáp ứng các điều kiện bên dưới");
                authSignUpContinue.setText("Tiếp tục");
            }
            case EMAIL -> {
                stepTitle.setText("Nhập email");
                stepHelp.setText("Dùng địa chỉ email của bạn để có thể khôi phục tài khoản.");
                authSignUpContinue.setText("Tiếp tục");
            }
            case PROFILE -> {
                stepTitle.setText("Thông tin cá nhân");
                stepHelp.setText("Thêm thông tin để hoàn tất");
                authSignUpContinue.setText("Hoàn tất đăng ký");
            }
        }
    }

    @Override
    public void onLeave() {
        submitGuard.cancel();
        authSignUpPassword.clear();
        authSignUpPasswordConfirm.clear();
    }
}
