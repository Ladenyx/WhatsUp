package com.chatsystem.user.controller.profile;

import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.desktop.client.ApiClientException;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.common.dto.profile.ProfileData;
import com.chatsystem.common.dto.profile.EmailChangeChallengeResponse;
import com.chatsystem.user.controller.auth.VerifyEmailController;
import javafx.scene.Node;
import javafx.scene.control.TabPane;
import java.time.Instant;
import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.user.UserApplication;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.DialogViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.control.ConversationAvatar;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.StageStyle;
import javafx.util.StringConverter;
import org.kordamp.ikonli.javafx.FontIcon;

/** Live profile/security flows; E2EE controls and offline previews remain independent. */
public final class ProfileController implements DialogViewController {
    private static final String CURRENT_EMAIL = ProfileController.class.getName() + ".email";
    private static final PseudoClass RULE_MET = PseudoClass.getPseudoClass("met");
    private static final PseudoClass RULE_PROGRESS_FILLED = PseudoClass.getPseudoClass("filled");
    private static final PseudoClass RULE_PROGRESS_COMPLETE = PseudoClass.getPseudoClass("complete");

    @FXML private TabPane profileTabs;
    @FXML private VBox profileDetails, emailVerification;
    @FXML private VerifyEmailController emailVerificationController;
    @FXML private TextField emailPasswordVisible;
    @FXML private Button showEmailPassword;
    @FXML private Label emailRequestNotice;
    private boolean emailChallengeActive;
    private boolean emailVerificationEntered;
    private Dialog<ButtonType> profileDialog;

    @FXML private TextField username;
    @FXML private Label accountName;
    @FXML private Label accountInitials;
    @FXML private TextField fullName;
    @FXML private TextField address;
    @FXML private TextField email;
    @FXML private DatePicker birthDate;
    @FXML private RadioButton genderMale;
    @FXML private RadioButton genderFemale;
    @FXML private RadioButton genderOther;
    private final ToggleGroup gender = new ToggleGroup();

    @FXML private Button changeEmailButton, updateEmail, cancelEmailChange, passwordSave;
    @FXML private VBox emailChangeForm;
    @FXML private TextField newEmail;
    @FXML private PasswordField emailPassword;
    @FXML private Label emailError;
    @FXML private Label emailPasswordError;
    @FXML private Label nameError;
    @FXML private Label addressError;
    @FXML private Label dateError;
    @FXML private Label profileNotice;
    @FXML private Button profileSave;
    @FXML private Button profileRetry;
    @FXML private Button clearGenderButton;

    @FXML private PasswordField currentPassword;
    @FXML private PasswordField newPassword;
    @FXML private PasswordField confirmPassword;
    @FXML private Label passwordNotice;
    @FXML private Label currentPasswordError;
    @FXML private Label newPasswordError;
    @FXML private Label confirmPasswordError;
    @FXML private TextField currentPasswordVisible;
    @FXML private TextField newPasswordVisible;
    @FXML private TextField confirmPasswordVisible;
    @FXML private Button showCurrentPassword;
    @FXML private Button showNewPassword;
    @FXML private Button showConfirmPassword;
    @FXML private HBox passwordRulesProgress;
    @FXML private Label passwordRulesCount;
    @FXML private Label passwordLength;
    @FXML private Label passwordUpper;
    @FXML private Label passwordLower;
    @FXML private Label passwordDigit;
    @FXML private Label passwordSymbol;

    @FXML private Label deviceStatusLabel;
    @FXML private VBox keyStatus;
    @FXML private VBox keyForm;
    @FXML private HBox keyDigits;
    @FXML private HBox keyConfirmDigits;
    @FXML private Label keyError;
    @FXML private Button keySubmit;
    private final List<PasswordField> keyFields = new ArrayList<>();
    private final List<PasswordField> keyConfirmation = new ArrayList<>();
    private boolean pastingKey;
    private ViewNavigator navigator;
    private boolean profileLoaded;
    private boolean liveProfile;
    private boolean profileActive;
    private boolean profileBusy;
    private Object loadedProfileSession;
    private ProfileUpdateRequest savedProfile;
    private SubmitActionGuard profileGuard;
    private SubmitActionGuard securityGuard;
    private Runnable resetEmailPasswordVisibility = () -> {};
    private boolean securityBusy;
    private String returnNotice = "";

    @FXML
    private void initialize() {
        var catalog = UserViews.CONVERSATIONS_DATA;
        var account = catalog.user(catalog.currentUserId());
        username.setText(account.username());
        fullName.setText(account.fullName());
        email.setText(account.email());
        showIdentity(account.fullName());
        genderMale.setToggleGroup(gender);
        genderFemale.setToggleGroup(gender);
        genderOther.setToggleGroup(gender);

        for (Label feedback : List.of(nameError, addressError, dateError, emailError, emailPasswordError,
                currentPasswordError, newPasswordError, confirmPasswordError, keyError, profileNotice, passwordNotice, emailRequestNotice)) {
            feedback.visibleProperty().bind(feedback.textProperty().isNotEmpty());
            feedback.managedProperty().bind(feedback.visibleProperty());
        }

        initKeyDigits(keyDigits, keyFields, "profileKey", "Mã khôi phục");
        initKeyDigits(keyConfirmDigits, keyConfirmation, "profileKeyConfirm", "Mã khôi phục nhập lại");
        updateKeySubmit();

        resetEmailPasswordVisibility = bridge(emailPassword, emailPasswordVisible, showEmailPassword);
        bridge(currentPassword, currentPasswordVisible, showCurrentPassword);
        bridge(newPassword, newPasswordVisible, showNewPassword);
        bridge(confirmPassword, confirmPasswordVisible, showConfirmPassword);
        for (Label rule : List.of(passwordLength, passwordUpper, passwordLower, passwordDigit, passwordSymbol)) {
            FontIcon icon = new FontIcon("fth-circle");
            icon.setIconSize(12);
            icon.setMouseTransparent(true);
            rule.setGraphic(icon);
        }
        updatePasswordRules();

        newPassword.textProperty().addListener((observable, old, value) -> {
            updatePasswordRules();
            updateConfirmation();
        });
        confirmPassword.textProperty().addListener((observable, old, value) -> updateConfirmation());

        setupDatePicker();
        securityGuard = new SubmitActionGuard(this::profileSessionMarker, busy -> {
            securityBusy = busy;
            updateSecurityControls();
            updateProfileControls();
        });
        profileGuard = new SubmitActionGuard(this::profileSessionMarker, busy -> {
            profileBusy = busy;
            updateProfileControls();
        });
    }

    private void updateSecurityControls() {
        boolean unavailable = !profileActive || profileBusy || securityBusy || (liveProfile && (!profileLoaded
                || !Objects.equals(loadedProfileSession, profileSessionMarker())));
        changeEmailButton.setDisable(unavailable);
        updateEmail.setDisable(unavailable);
        cancelEmailChange.setDisable(securityBusy);
        newEmail.setDisable(unavailable);
        emailPassword.setDisable(unavailable);
        emailPasswordVisible.setDisable(unavailable);
        showEmailPassword.setDisable(unavailable);
        passwordSave.setDisable(unavailable);
        for (var field : List.of(currentPassword, newPassword, confirmPassword, currentPasswordVisible, newPasswordVisible, confirmPasswordVisible)) {
            field.setDisable(unavailable);
        }
        for (var button : List.of(showCurrentPassword, showNewPassword, showConfirmPassword)) { button.setDisable(unavailable); }
    }

    private void showIdentity(String name) {
        accountName.setText(name);
        accountInitials.setText(name.isBlank() ? "" : ConversationAvatar.initials(name));
    }

    private void setupDatePicker() {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        birthDate.setConverter(new StringConverter<>() {
            @Override
            public String toString(LocalDate date) {
                return date != null ? formatter.format(date) : "";
            }

            @Override
            public LocalDate fromString(String string) {
                if (string != null && !string.trim().isEmpty()) {
                    try {
                        return LocalDate.parse(string.trim(),
                                DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));
                    } catch (Exception ignored) {
                        // A blur commits the converter result. Keep the last value so an invalid
                        // draft is not silently converted to a request that clears the birthday.
                        dateError.setText("Ngày sinh không hợp lệ");
                        return birthDate.getValue();
                    }
                }
                return null;
            }
        });
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        this.navigator = navigator;
        profileGuard.cancel();
        profileActive = true;
        liveProfile = UserApplication.getAuthService(navigator).isPresent();
        showProfilePage(profileDetails);
        changeEmailButton.setVisible(true);
        changeEmailButton.setManaged(true);
        clearProfileErrors();
        profileNotice.setText("");
        profileNotice.pseudoClassStateChanged(PseudoClass.getPseudoClass("error"), false);
        showProfileRetry(false);
        if (liveProfile) {
            reloadProfile();
        } else if (navigator != null
                && navigator.getRoot().getProperties().get(CURRENT_EMAIL) instanceof String value) {
            email.setText(value);
        }
        updateProfileControls();
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        returnNotice = input instanceof UserViewInputs.ProfileNotice notice ? notice.message() : "";
        onEnter(navigator, view);
        if (!liveProfile) { profileNotice.setText(returnNotice); returnNotice = ""; }
    }

    @FXML
    private void reloadProfile() {
        if (!profileActive || !liveProfile || profileGuard.isSubmitting()) {
            return;
        }
        clearProfileFields();
        clearProfileErrors();
        profileLoaded = false;
        loadedProfileSession = null;
        showProfileRetry(false);
        profileNotice.setText("Đang tải hồ sơ...");
        Object expectedSession = profileSessionMarker();
        var service = UserApplication.getAuthService(navigator).orElseThrow();
        profileGuard.submit(service::getProfile, profile -> {
            fillProfile(profile);
            profileLoaded = true;
            loadedProfileSession = expectedSession;
            profileNotice.setText(returnNotice);
            returnNotice = "";
            updateProfileControls();
        }, failure -> {
            profileNotice.setText(failure.message());
            showProfileRetry(!failure.isPermissionOrSessionLoss());
            updateProfileControls();
        });
    }

    private Object profileSessionMarker() {
        return navigator == null ? null : UserApplication.getAuthService(navigator)
                .flatMap(service -> service.sessionStore().sessionToken()).orElse(null);
    }

    private void updateProfileControls() {
        boolean unavailable = liveProfile && (!profileLoaded
                || !Objects.equals(loadedProfileSession, profileSessionMarker()));
        boolean disabled = !profileActive || profileBusy || securityBusy || unavailable;
        fullName.setDisable(disabled);
        address.setDisable(disabled);
        birthDate.setDisable(disabled);
        genderMale.setDisable(disabled);
        genderFemale.setDisable(disabled);
        genderOther.setDisable(disabled);
        clearGenderButton.setDisable(disabled);
        profileSave.setDisable(disabled);
        profileSave.setText(profileBusy && profileLoaded ? "Đang lưu..." : "Lưu thay đổi");
        profileRetry.setDisable(profileBusy || securityBusy);
        updateSecurityControls();
    }

    private void clearProfileFields() {
        savedProfile = null;
        username.clear();
        fullName.clear();
        email.clear();
        address.clear();
        birthDate.setValue(null);
        birthDate.getEditor().clear();
        gender.selectToggle(null);
        showIdentity("");
        emailChangeForm.setVisible(false);
        emailChangeForm.setManaged(false);
        newEmail.clear();
        emailPassword.clear();
    }

    private void clearProfileErrors() {
        nameError.setText("");
        addressError.setText("");
        dateError.setText("");
        emailError.setText("");
        emailPasswordError.setText("");
        emailRequestNotice.setText("");
    }

    private void showProfileRetry(boolean shown) {
        profileRetry.setVisible(shown);
        profileRetry.setManaged(shown);
    }

    private void fillProfile(ProfileData profile) {
        savedProfile = new ProfileUpdateRequest(stripNameWhitespace(profile.fullName()),
                normalizeAddress(profile.address()), profile.dateOfBirth(), profile.gender());
        username.setText(profile.username());
        email.setText(profile.email());
        fullName.setText(profile.fullName());
        address.setText(profile.address() == null ? "" : profile.address());
        birthDate.setValue(profile.dateOfBirth());
        gender.selectToggle(profile.gender() == null ? null : switch (profile.gender()) {
            case MALE -> genderMale;
            case FEMALE -> genderFemale;
            case OTHER -> genderOther;
        });
        showIdentity(profile.fullName());
    }

    @FXML
    private void saveProfile() {
        if (!profileActive || profileGuard.isSubmitting()) {
            return;
        }
        profileNotice.setText("");
        if (liveProfile && (!profileLoaded
                || !Objects.equals(loadedProfileSession, profileSessionMarker()))) {
            clearProfileFields();
            profileLoaded = false;
            profileNotice.setText("Không thể lưu khi chưa tải được hồ sơ cho phiên hiện tại.");
            updateProfileControls();
            return;
        }
        String name = stripNameWhitespace(fullName.getText());
        if (!validateProfile(name)) {
            return;
        }
        var service = UserApplication.getAuthService(navigator);
        if (!liveProfile) {
            fullName.setText(name);
            showIdentity(name);
            profileNotice.setText("Đã lưu thay đổi hồ sơ");
            return;
        }
        String raw = birthDate.getEditor().getText().trim();
        LocalDate date = raw.isEmpty() ? null : LocalDate.parse(raw,
                DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));
        Gender selected = gender.getSelectedToggle() == genderMale ? Gender.MALE
                : gender.getSelectedToggle() == genderFemale ? Gender.FEMALE
                : gender.getSelectedToggle() == genderOther ? Gender.OTHER : null;
        var update = new ProfileUpdateRequest(name, normalizeAddress(address.getText()), date, selected);
        if (update.equals(savedProfile)) {
            profileNotice.setText("Chưa có thay đổi để lưu");
            return;
        }
        profileGuard.submit(() -> service.orElseThrow().updateProfile(update), profile -> {
            fillProfile(profile);
            profileNotice.setText("Đã lưu thay đổi hồ sơ");
        }, this::onProfileSaveFailure);
    }

    private void onProfileSaveFailure(LoadFailure failure) {
        if (failure.isPermissionOrSessionLoss()) {
            clearProfileFields();
            profileLoaded = false;
            loadedProfileSession = null;
        }
        profileNotice.setText(failure.message());
        updateProfileControls();
    }

    private static String normalizeAddress(String value) {
        String normalized = value == null ? "" : stripNameWhitespace(value);
        return normalized.isEmpty() ? null : normalized;
    }

    private static String stripNameWhitespace(String name) {
        int start = 0;
        int end = name.length();
        while (start < end && isNameWhitespace(name.charAt(start))) {
            start++;
        }
        while (end > start && isNameWhitespace(name.charAt(end - 1))) {
            end--;
        }
        return name.substring(start, end);
    }

    private static boolean isNameWhitespace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value) || value == '\u0085';
    }

    private boolean validateProfile(String name) {
        String addr = stripNameWhitespace(address.getText());
        nameError.setText(name.isEmpty() ? "Nhập họ tên"
                : name.indexOf('\0') >= 0 ? "Họ tên chứa ký tự không hợp lệ"
                : name.codePointCount(0, name.length()) > 100 ? "Họ tên tối đa 100 ký tự" : "");
        addressError.setText(addr.indexOf('\0') >= 0 ? "Địa chỉ chứa ký tự không hợp lệ"
                : addr.codePointCount(0, addr.length()) > 255 ? "Địa chỉ tối đa 255 ký tự" : "");
        try {
            String raw = birthDate.getEditor().getText().trim();
            LocalDate date = raw.isEmpty() ? null : LocalDate.parse(raw,
                    DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));
            dateError.setText(date != null && (date.getYear() < 1
                    || date.isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))))
                    ? "Ngày sinh không hợp lệ" : "");
        } catch (Exception ex) {
            dateError.setText("Ngày sinh không hợp lệ");
        }
        return nameError.getText().isEmpty() && addressError.getText().isEmpty() && dateError.getText().isEmpty();
    }

    @FXML
    private void clearGender() {
        gender.selectToggle(null);
    }

    @FXML
    private void changeEmail() {
        if (!profileActive || securityBusy || (liveProfile && !profileLoaded)) { return; }
        showProfilePage(emailChangeForm);
        emailRequestNotice.setText("");
        profileNotice.setText("");
        newEmail.requestFocus();
    }

    @FXML
    private void cancelEmailChange() {
        resetEmailPasswordVisibility.run();
        emailPassword.clear();
        newEmail.clear();
        emailError.setText("");
        emailPasswordError.setText("");
        emailRequestNotice.setText("");
        showProfilePage(profileDetails);
        changeEmailButton.requestFocus();
    }

    @FXML
    private void requestEmailVerification() {
        if (!profileActive || securityGuard.isSubmitting() || (liveProfile && !profileLoaded)) { return; }
        String proposed = newEmail.getText().trim();
        String current = emailPassword.getText();
        validateNewEmail();
        emailPasswordError.setText(current.isEmpty() ? "Nhập mật khẩu hiện tại" : "");
        if (!emailError.getText().isEmpty() || !emailPasswordError.getText().isEmpty()) {
            return;
        }
        if (liveProfile) {
            var auth = UserApplication.getAuthService(navigator).orElseThrow();
            securityGuard.submit(() -> auth.requestEmailChange(proposed, current), challenge -> {
                showEmailVerification(challenge, null);
            }, failure -> {
                if (sessionLost(failure)) { return; }
                String field = failure.cause() instanceof ApiClientException error
                        ? error.apiError().flatMap(api -> api.details().stream().findFirst()).map(detail -> detail.field()).orElse("") : "";
                if (field.equals("currentPassword")) { emailPasswordError.setText(failure.message()); }
                else if (field.equals("newEmail") || failure.httpStatus() == 409) { emailError.setText(failure.message()); }
                else { emailRequestNotice.setText(failure.message()); }
            });
            return;
        }
        var preview = new ProfileData(username.getText(), proposed, fullName.getText(), address.getText(),
                birthDate.getValue(), gender.getSelectedToggle() == genderMale ? Gender.MALE
                : gender.getSelectedToggle() == genderFemale ? Gender.FEMALE
                : gender.getSelectedToggle() == genderOther ? Gender.OTHER : null);
        Instant now = Instant.now();
        String masked = proposed.substring(0, 1) + "***" + proposed.substring(proposed.indexOf('@'));
        showEmailVerification(new EmailChangeChallengeResponse(masked, now.plusSeconds(600), now.plusSeconds(60)), preview);
    }

    private void showEmailVerification(EmailChangeChallengeResponse challenge, ProfileData preview) {
        resetEmailPasswordVisibility.run();
        emailPassword.clear();
        emailChallengeActive = true;
        showProfilePage(emailVerification);
        emailVerificationEntered = true;
        emailVerificationController.onEnter(navigator, UserViews.VERIFY_EMAIL,
                new UserViewInputs.ProfileEmailVerification(challenge, profile -> {
                    UserApplication.getAuthService(navigator).ifPresent(auth -> auth.acceptProfileEmail(profile));
                    if (!liveProfile) { navigator.getRoot().getProperties().put(CURRENT_EMAIL, profile.email()); }
                    fillProfile(profile);
                    returnToProfile("Đã cập nhật email", false);
                }, () -> returnToProfile("", false), message -> returnToProfile(message, true)));
        emailVerificationController.setPreviewProfile(preview);
        emailVerification.lookup("#authVerifyDigit1").requestFocus();
    }

    private void showProfilePage(Node page) {
        for (Node candidate : List.of(profileDetails, emailChangeForm, emailVerification)) {
            candidate.setVisible(candidate == page);
            candidate.setManaged(candidate == page);
        }
        profileTabs.setPrefWidth(page == profileDetails ? 640 : 720);
        profileTabs.setPrefHeight(page == profileDetails ? 448 : 650);
        if (profileDialog != null) {
            boolean emailStep = page != profileDetails;
            var pane = profileDialog.getDialogPane();
            pane.getStyleClass().remove("profile-email-dialog");
            if (emailStep) { pane.getStyleClass().add("profile-email-dialog"); }
            if (emailStep) {
                Label title = new Label("Hồ sơ & Bảo mật");
                title.getStyleClass().add("profile-email-dialog-title");
                HBox.setHgrow(title, javafx.scene.layout.Priority.ALWAYS);
                title.setMaxWidth(Double.MAX_VALUE);
                Button close = new Button("×");
                close.setAccessibleText("Đóng Hồ sơ & Bảo mật");
                close.getStyleClass().add("profile-email-dialog-close");
                close.setOnAction(event -> profileDialog.close());
                HBox header = new HBox(12, title, close);
                header.getStyleClass().add("profile-email-dialog-header");
                header.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                pane.setHeader(header);
            } else { pane.setHeader(null); }
            Node buttons = pane.lookup(".button-bar");
            if (buttons != null) { buttons.setVisible(!emailStep); buttons.setManaged(!emailStep); }
            profileDialog.setWidth(emailStep ? 720 : 640);
            profileDialog.setHeight(emailStep ? Math.min(790, javafx.stage.Screen.getPrimary().getVisualBounds().getHeight() - 48) : 520);
        }
    }

    @Override
    public void configureDialog(Dialog<ButtonType> dialog) {
        profileDialog = dialog;
        dialog.getDialogPane().getStylesheets().add(Objects.requireNonNull(
                getClass().getResource("/com/chatsystem/user/css/profile.css")).toExternalForm());
    }

    private void validateNewEmail() {
        String proposed = newEmail.getText().trim();
        String error = AccountInputErrors.email(proposed);
        emailError.setText(!error.isEmpty() ? error
                : proposed.equalsIgnoreCase(email.getText()) ? "Dùng email khác với email hiện tại" : "");
    }

    @FXML
    private void changePassword() {
        if (!profileActive || securityGuard.isSubmitting() || (liveProfile && !profileLoaded) || !validatePassword()) { return; }
        passwordNotice.setText("");
        if (liveProfile) {
            String current = currentPassword.getText();
            String next = newPassword.getText();
            securityGuard.submit(() -> UserApplication.getAuthService(navigator).orElseThrow().changePassword(current, next),
                    ignored -> passwordChanged(), failure -> {
                        if (sessionLost(failure)) { return; }
                        if (failure.cause() instanceof ApiClientException error && error.apiError().isPresent()) {
                            for (var detail : error.apiError().orElseThrow().details()) {
                                if (detail.field().equals("currentPassword")) { currentPasswordError.setText(detail.message()); return; }
                                if (detail.field().equals("newPassword")) { newPasswordError.setText(detail.message()); return; }
                            }
                        }
                        passwordNotice.setText(failure.message());
                    });
            return;
        }
        passwordChanged();
    }

    private void passwordChanged() {
        passwordNotice.setText("Đã đổi mật khẩu");
        currentPassword.clear();
        newPassword.clear();
        confirmPassword.clear();
    }

    private void returnToProfile(String notice, boolean error) {
        emailChallengeActive = false;
        emailVerificationController.onLeave();
        cancelEmailChange();
        profileNotice.pseudoClassStateChanged(PseudoClass.getPseudoClass("error"), error);
        profileNotice.setText(notice);
    }

    private boolean sessionLost(LoadFailure failure) {
        if (!failure.isPermissionOrSessionLoss()) { return false; }
        closeDialog();
        UserApplication.getAuthService(navigator).ifPresent(auth -> auth.sessionStore().clear());
        navigator.reset(UserViews.SIGN_IN, new UserViewInputs.SignInReason(failure.message()));
        return true;
    }

    private boolean validatePassword() {
        String curr = currentPassword.getText();
        String next = newPassword.getText();
        String confirm = confirmPassword.getText();
        currentPasswordError.setText(curr.isEmpty() ? "Nhập mật khẩu hiện tại" : "");
        boolean valid = next.length() >= 8 && next.length() <= 128
                && next.chars().anyMatch(c -> c >= 'A' && c <= 'Z')
                && next.chars().anyMatch(c -> c >= 'a' && c <= 'z')
                && next.chars().anyMatch(c -> c >= '0' && c <= '9')
                && next.chars().anyMatch(c -> c >= '!' && c <= '~' && !Character.isLetterOrDigit(c));
        newPasswordError.setText(next.isEmpty() ? "Nhập mật khẩu mới"
                : valid ? "" : "Dùng 8–128 ký tự với đủ chữ hoa, chữ thường, số và ký tự đặc biệt");
        confirmPasswordError.setText(confirm.isEmpty() ? "Nhập lại mật khẩu mới"
                : !next.equals(confirm) ? "Mật khẩu nhập lại chưa khớp" : "");
        return currentPasswordError.getText().isEmpty() && newPasswordError.getText().isEmpty()
                && confirmPasswordError.getText().isEmpty();
    }

    @FXML
    private void openKeys() {
        keyStatus.setVisible(false);
        keyStatus.setManaged(false);
        keyForm.setManaged(true);
        keyForm.setVisible(true);
        if (!keyFields.isEmpty()) {
            keyFields.getFirst().requestFocus();
        }
    }

    private void closeDialog() {
        if (username != null && username.getScene() != null && username.getScene().getWindow() != null) {
            username.getScene().getWindow().hide();
        }
    }

    @FXML
    private void openKeySetupScreen() {
        closeDialog();
        if (navigator != null) {
            navigator.navigate(UserViews.E2EE_KEY_SETUP);
        }
    }

    private void initKeyDigits(HBox row, List<PasswordField> fields, String prefix, String fieldName) {
        for (int i = 0; i < 6; i++) {
            PasswordField field = new PasswordField();
            field.setId(prefix + (i + 1));
            field.setAccessibleText(fieldName + ", chữ số " + (i + 1));
            field.getStyleClass().add("profile-key-digit");
            field.setTextFormatter(new TextFormatter<>(change -> {
                String text = change.getText();
                return text.matches("[0-9]*") && change.getControlNewText().length() <= 1 ? change : null;
            }));
            final int index = i;
            field.textProperty().addListener((observable, old, value) -> {
                if (!pastingKey && value != null && value.length() == 1 && index < 5) {
                    Platform.runLater(() -> fields.get(index + 1).requestFocus());
                }
                updateKeySubmit();
            });
            field.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.BACK_SPACE && field.getText().isEmpty() && index > 0) {
                    fields.get(index - 1).requestFocus();
                    event.consume();
                }
            });
            fields.add(field);
            row.getChildren().add(field);
        }
    }

    private void updateKeySubmit() {
        keySubmit.setDisable(keyFields.size() != 6 || keyConfirmation.size() != 6
                || keyFields.stream().anyMatch(field -> !field.getText().matches("[0-9]"))
                || keyConfirmation.stream().anyMatch(field -> !field.getText().matches("[0-9]")));
    }

    private String keyText(List<PasswordField> fields) {
        StringBuilder code = new StringBuilder(6);
        fields.forEach(field -> code.append(field.getText()));
        return code.toString();
    }

    @FXML
    private void submitKey() {
        if (keySubmit.isDisabled()) {
            return;
        }
        if (!keyText(keyFields).equals(keyText(keyConfirmation))) {
            keyError.setText("Mã nhập lại chưa khớp");
            keyConfirmation.getFirst().requestFocus();
            return;
        }
        clearKey();
        keyError.setText("");
        keyForm.setVisible(false);
        keyForm.setManaged(false);
        keyStatus.setManaged(true);
        keyStatus.setVisible(true);
        if (deviceStatusLabel != null) {
            deviceStatusLabel.setText("Đã thiết lập mã khôi phục");
        }
    }

    @FXML
    private void cancelKey() {
        clearKey();
        keyError.setText("");
        keyForm.setVisible(false);
        keyForm.setManaged(false);
        keyStatus.setManaged(true);
        keyStatus.setVisible(true);
    }

    private void clearKey() {
        pastingKey = true;
        keyFields.forEach(PasswordField::clear);
        keyConfirmation.forEach(PasswordField::clear);
        pastingKey = false;
        updateKeySubmit();
    }

    @FXML
    private void forgotPassword() {
        Dialog<ButtonType> confirm = new Dialog<>();
        if (currentPassword.getScene() != null && currentPassword.getScene().getWindow() != null) {
            confirm.initOwner(currentPassword.getScene().getWindow());
        }
        confirm.initModality(Modality.WINDOW_MODAL);
        confirm.initStyle(StageStyle.UNDECORATED);
        confirm.setTitle("Quên mật khẩu?");

        var pane = confirm.getDialogPane();
        pane.getStyleClass().add("profile-confirm-dialog");
        pane.setPrefWidth(400);

        Label title = new Label("Quên mật khẩu?");
        title.getStyleClass().add("profile-confirm-title");
        title.setWrapText(true);
        Label description = new Label(
                "Bạn sẽ chuyển sang màn hình khôi phục mật khẩu. Tiếp tục?");
        description.getStyleClass().add("profile-confirm-detail");
        description.setWrapText(true);
        pane.setContent(new VBox(8, title, description));

        ButtonType cancel = new ButtonType("Quay lại", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType proceed = new ButtonType("Tiếp tục", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(cancel, proceed);

        Button cancelButton = (Button) pane.lookupButton(cancel);
        cancelButton.getStyleClass().add("profile-dialog-cancel");
        cancelButton.setDefaultButton(true);
        ButtonBar.setButtonUniformSize(cancelButton, false);

        Button proceedButton = (Button) pane.lookupButton(proceed);
        proceedButton.getStyleClass().addAll("profile-button", "accent");
        proceedButton.setDefaultButton(false);
        ButtonBar.setButtonUniformSize(proceedButton, false);

        if (navigator != null) {
            navigator.themes().apply(pane);
        }
        pane.getStylesheets().add(Objects.requireNonNull(
                ProfileController.class.getResource("/com/chatsystem/user/css/profile.css")).toExternalForm());

        Platform.runLater(cancelButton::requestFocus);
        cancelButton.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene != null) {
                cancelButton.requestFocus();
            }
        });

        if (confirm.showAndWait().orElse(cancel) == proceed) {
            String hint = username.getText();
            closeDialog();
            if (navigator != null) {
                UserApplication.getAuthService(navigator).ifPresent(auth -> auth.logout().exceptionally(failure -> null));
                navigator.reset(UserViews.FORGOT_PASSWORD, new UserViewInputs.ForgotUsername(hint));
            }
        }
    }

    private void updateConfirmation() {
        String confirm = confirmPassword.getText();
        confirmPasswordError.setText(!confirm.isEmpty() && !confirm.equals(newPassword.getText())
                ? "Mật khẩu nhập lại chưa khớp" : "");
    }

    private void updatePasswordRules() {
        String value = newPassword.getText() == null ? "" : newPassword.getText();
        int met = showRule(passwordLength, value.length() >= 8 && value.length() <= 128, "8–128 ký tự");
        met += showRule(passwordUpper, value.chars().anyMatch(c -> c >= 'A' && c <= 'Z'), "Ít nhất 1 chữ hoa");
        met += showRule(passwordLower, value.chars().anyMatch(c -> c >= 'a' && c <= 'z'), "Ít nhất 1 chữ thường");
        met += showRule(passwordDigit, value.chars().anyMatch(c -> c >= '0' && c <= '9'), "Ít nhất 1 chữ số");
        met += showRule(passwordSymbol, value.chars().anyMatch(c -> c >= '!' && c <= '~'
                && !Character.isLetterOrDigit(c)), "Ít nhất 1 ký tự đặc biệt");
        var segments = passwordRulesProgress.getChildren();
        int total = segments.size();
        for (int i = 0; i < total; i++) {
            var segment = segments.get(i);
            segment.pseudoClassStateChanged(RULE_PROGRESS_FILLED, i < met);
            segment.pseudoClassStateChanged(RULE_PROGRESS_COMPLETE, met == total);
        }
        passwordRulesCount.setText(met + "/" + total);
        passwordRulesCount.setAccessibleText("Đáp ứng " + met + " trên " + total + " yêu cầu mật khẩu");
    }

    private static int showRule(Label label, boolean matches, String text) {
        label.setText(text);
        label.setAccessibleText(text + (matches ? ", đã đạt" : ", chưa đạt"));
        ((FontIcon) label.getGraphic()).setIconLiteral(matches ? "fth-check-circle" : "fth-circle");
        label.pseudoClassStateChanged(RULE_MET, matches);
        return matches ? 1 : 0;
    }

    private static Runnable bridge(PasswordField masked, TextField visible, Button button) {
        Node hiddenIcon = button.getGraphic();
        FontIcon shownIcon = new FontIcon("fth-eye");
        shownIcon.setIconSize(hiddenIcon instanceof FontIcon icon ? icon.getIconSize() : 16);
        shownIcon.setMouseTransparent(true);
        String fieldName = masked.getAccessibleText().toLowerCase(Locale.ROOT);
        visible.textProperty().bindBidirectional(masked.textProperty());
        Runnable reset = () -> {
            visible.setVisible(false);
            visible.setManaged(false);
            masked.setVisible(true);
            masked.setManaged(true);
            button.setText("Hiện");
            button.setAccessibleText("Hiện " + fieldName);
            button.setGraphic(hiddenIcon);
        };
        button.setOnAction(event -> {
            boolean reveal = !visible.isVisible();
            TextField previous = reveal ? masked : visible;
            int anchor = previous.getAnchor();
            int caret = previous.getCaretPosition();
            if (reveal) {
                visible.setVisible(true);
                visible.setManaged(true);
                masked.setVisible(false);
                masked.setManaged(false);
                button.setText("Ẩn");
                button.setAccessibleText("Ẩn " + fieldName);
                button.setGraphic(shownIcon);
            } else {
                reset.run();
            }
            TextField next = reveal ? visible : masked;
            next.requestFocus();
            next.selectRange(anchor, caret);
        });
        return reset;
    }

    @Override
    public void onLeave() {
        profileActive = false;
        profileGuard.cancel();
        securityGuard.cancel();
        if (emailVerificationEntered) {
            if (emailChallengeActive) { emailVerificationController.onClose(); }
            else { emailVerificationController.onLeave(); }
        }
        emailChallengeActive = false;
        profileLoaded = false;
        loadedProfileSession = null;
        if (liveProfile) {
            clearProfileFields();
        }
        updateProfileControls();
        clearKey();
        resetEmailPasswordVisibility.run();
        if (emailPassword != null) emailPassword.clear();
        if (currentPassword != null) currentPassword.clear();
        if (newPassword != null) newPassword.clear();
        if (confirmPassword != null) confirmPassword.clear();
    }
}
