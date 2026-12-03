package com.chatsystem.admin.controller.dialogs;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.mock.UserManagementFixtures;
import com.chatsystem.admin.navigation.AdminViewInputs;
import com.chatsystem.admin.service.AdminUserManagementService;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.DialogViewController;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.UUID;
import java.util.regex.Pattern;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.util.converter.LocalDateStringConverter;

public final class EditUserController implements DialogViewController {
    private static final String UNSPECIFIED = "Chưa cung cấp";
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{6,30}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@.\\s]+(\\.[^@.\\s]+)*$");

    @FXML private VBox userForm;
    @FXML private Label formTitle;
    @FXML private Label formSubtitle;
    @FXML private Label usernameLabel;
    @FXML private TextField username;
    @FXML private TextField fullName;
    @FXML private TextField email;
    @FXML private TextField address;
    @FXML private DatePicker birthDate;
    @FXML private ComboBox<String> gender;
    @FXML private Label dialogError;

    private final BooleanProperty submitting = new SimpleBooleanProperty(false);
    private SubmitActionGuard submitGuard;
    private boolean editing;
    private UUID targetUserId;
    private Runnable onSaved;

    @FXML
    private void initialize() {
        birthDate.setConverter(new LocalDateStringConverter(DATE_FORMAT, DATE_FORMAT));
        gender.getItems().setAll(UNSPECIFIED, "Nam", "Nữ", "Khác");
        gender.getSelectionModel().selectFirst();
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        clearError();
        if (input instanceof AdminViewInputs.CreateUser create) {
            editing = false;
            onSaved = create.onSaved();
        } else if (input instanceof AdminViewInputs.EditUser edit) {
            editing = true;
            onSaved = edit.onSaved();
            populateForEdit(edit);
        } else {
            editing = false;
            onSaved = null;
        }

        if (userForm.getParent() instanceof DialogPane pane) {
            Button submit = UserDialogButtons.install(pane, editing ? "Lưu hồ sơ" : "Tạo tài khoản", false);
            submit.disableProperty().bind(Bindings.createBooleanBinding(
                    () -> submitting.get()
                            || username.getText().isBlank()
                            || fullName.getText().isBlank()
                            || email.getText().isBlank()
                            || (editing && managementService().isLiveBackend() && targetUserId == null),
                    submitting, username.textProperty(), fullName.textProperty(), email.textProperty()));
        }
    }

    @Override
    public void configureDialog(Dialog<ButtonType> dialog) {
        if (!managementService().isLiveBackend()) {
            return;
        }
        DialogPane pane = dialog.getDialogPane();
        ButtonType submitType = findSubmitType(pane);
        Button submitButton = (Button) pane.lookupButton(submitType);
        Button cancelButton = (Button) pane.lookupButton(findCancelType(pane));
        if (cancelButton != null) {
            cancelButton.disableProperty().bind(submitting);
        }
        submitGuard = new SubmitActionGuard(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                submitting::set
        );
        if (submitButton != null) {
            submitButton.addEventFilter(ActionEvent.ACTION, event -> {
                event.consume();
                submitLive(dialog, submitType);
            });
        }
    }

    @Override
    public void onLeave() {
        if (submitGuard != null) {
            submitGuard.close();
            submitGuard = null;
        }
    }

    private void populateForEdit(AdminViewInputs.EditUser edit) {
        formTitle.setText("Sửa hồ sơ");
        usernameLabel.setText("Tên đăng nhập · chỉ đọc");
        username.setEditable(false);

        if (edit.detail() != null) {
            AdminUserDetailDto detail = edit.detail();
            targetUserId = detail.id();
            formSubtitle.setText("ID " + detail.id());
            username.setText(detail.username());
            fullName.setText(detail.fullName());
            email.setText(detail.email());
            address.setText(detail.address() == null ? "" : detail.address());
            birthDate.setValue(detail.dateOfBirth());
            gender.setValue(genderLabel(detail.gender()));
            return;
        }

        targetUserId = parseUuidOrNull(edit.userId());
        MockUser user = UserManagementFixtures.findUser(edit.userId()).orElse(null);
        formSubtitle.setText(user == null ? "Không tìm thấy thông tin tài khoản" : "ID " + user.id());
        if (user != null) {
            username.setText(user.username());
            fullName.setText(user.fullName());
            email.setText(user.email());
            address.setText(user.address());
            birthDate.setValue(user.birthDate().orElse(null));
            gender.setValue(switch (user.gender()) {
                case MALE -> "Nam";
                case FEMALE -> "Nữ";
                case UNSPECIFIED -> UNSPECIFIED;
            });
        }
    }

    private void submitLive(Dialog<ButtonType> dialog, ButtonType submitType) {
        clearError();
        ValidatedForm form;
        try {
            form = validateForm();
        } catch (IllegalArgumentException ex) {
            showError(ex.getMessage());
            return;
        }

        if (editing) {
            UUID userId = targetUserId;
            AdminUpdateUserRequest request = new AdminUpdateUserRequest(
                    form.fullName(), form.email(), form.address(), form.dateOfBirth(), form.gender());
            submitGuard.submit(
                    () -> managementService().updateUser(userId, request),
                    updated -> finishSuccess(dialog, submitType, null),
                    this::showFailure
            );
            return;
        }

        AdminCreateUserRequest request = new AdminCreateUserRequest(
                form.username(), form.fullName(), form.email(), form.address(), form.dateOfBirth(), form.gender());
        submitGuard.submit(
                () -> managementService().createUser(request),
                created -> finishSuccess(dialog, submitType, created),
                this::showFailure
        );
    }

    private void finishSuccess(Dialog<ButtonType> dialog, ButtonType submitType, AdminCreateUserResponse created) {
        if (onSaved != null) {
            onSaved.run();
        }
        dialog.setResult(submitType);
        dialog.close();
        if (created != null && !created.activationEmailSent()) {
            Platform.runLater(() -> showEmailWarning(created));
        }
    }

    private void showEmailWarning(AdminCreateUserResponse created) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Đã tạo tài khoản");
        alert.setHeaderText("Tài khoản @" + created.user().username() + " đã được tạo.");
        alert.setContentText("Không thể gửi email thông báo tự động: " + created.emailDeliveryError());
        alert.show();
    }

    private ValidatedForm validateForm() {
        String normalizedUsername = username.getText() == null ? "" : username.getText().strip();
        if (!editing && !USERNAME_PATTERN.matcher(normalizedUsername).matches()) {
            throw new IllegalArgumentException(
                    "Tên đăng nhập phải dài 6-30 ký tự, chỉ gồm chữ không dấu, số, _ hoặc -.");
        }
        String normalizedName = fullName.getText() == null ? "" : fullName.getText().strip();
        if (normalizedName.isEmpty() || normalizedName.length() > 100) {
            throw new IllegalArgumentException("Họ tên phải dài 1-100 ký tự.");
        }
        String normalizedEmail = email.getText() == null ? "" : email.getText().strip();
        if (normalizedEmail.isEmpty()
                || normalizedEmail.length() > 254
                || !EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new IllegalArgumentException("Địa chỉ email không hợp lệ.");
        }
        String normalizedAddress = address.getText() == null ? null : address.getText().strip();
        if (normalizedAddress != null && normalizedAddress.isEmpty()) {
            normalizedAddress = null;
        } else if (normalizedAddress != null && normalizedAddress.length() > 255) {
            throw new IllegalArgumentException("Địa chỉ không được vượt quá 255 ký tự.");
        }

        LocalDate dob = parseBirthDate();
        if (dob != null && dob.isAfter(LocalDate.now(VIETNAM_ZONE))) {
            throw new IllegalArgumentException("Ngày sinh không được ở tương lai.");
        }
        return new ValidatedForm(
                normalizedUsername,
                normalizedName,
                normalizedEmail,
                normalizedAddress,
                dob,
                parseGender(gender.getValue())
        );
    }

    private LocalDate parseBirthDate() {
        String raw = birthDate.getEditor() == null ? "" : birthDate.getEditor().getText();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            LocalDate parsed = DATE_FORMAT.parse(raw.strip(), LocalDate::from);
            birthDate.setValue(parsed);
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Ngày sinh phải đúng định dạng dd/mm/yyyy.");
        }
    }

    private void showFailure(LoadFailure failure) {
        showError(failure == null ? "Thao tác thất bại." : failure.message());
    }

    private void showError(String message) {
        dialogError.setText(message);
        dialogError.setManaged(true);
        dialogError.setVisible(true);
    }

    private void clearError() {
        dialogError.setText("");
        dialogError.setManaged(false);
        dialogError.setVisible(false);
    }

    private static String genderLabel(Gender g) {
        if (g == null) {
            return UNSPECIFIED;
        }
        return switch (g) {
            case MALE -> "Nam";
            case FEMALE -> "Nữ";
            case OTHER -> "Khác";
        };
    }

    private static Gender parseGender(String label) {
        if (label == null || label.equals(UNSPECIFIED)) {
            return null;
        }
        return switch (label) {
            case "Nam" -> Gender.MALE;
            case "Nữ" -> Gender.FEMALE;
            case "Khác" -> Gender.OTHER;
            default -> null;
        };
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static ButtonType findSubmitType(DialogPane pane) {
        return pane.getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE)
                .findFirst()
                .orElse(ButtonType.OK);
    }

    private static ButtonType findCancelType(DialogPane pane) {
        return pane.getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE)
                .findFirst()
                .orElse(ButtonType.CANCEL);
    }

    private static AdminUserManagementService managementService() {
        return AdminApplication.getServices().adminUserManagementService();
    }

    private record ValidatedForm(
            String username,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            Gender gender
    ) {
    }
}
