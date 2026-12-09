package com.chatsystem.admin.controller.dialogs;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.mock.UserManagementFixtures;
import com.chatsystem.admin.navigation.AdminViewInputs;
import com.chatsystem.admin.navigation.AdminViewInputs.Action;
import com.chatsystem.admin.service.AdminUserManagementService;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.navigation.DialogViewController;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

public final class ConfirmActionController implements DialogViewController {
    @FXML private VBox confirmation;
    @FXML private Label confirmationTitle;
    @FXML private Label account;
    @FXML private Label accountId;
    @FXML private Label consequences;
    @FXML private Label recipient;
    @FXML private Label preservationNotice;
    @FXML private Label dialogError;

    private final BooleanProperty submitting = new SimpleBooleanProperty(false);
    private SubmitActionGuard submitGuard;
    private AdminViewInputs.ConfirmAction inputAction;
    private UUID targetUserId;
    private String resolvedEmail;

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        clearError();
        if (!(input instanceof AdminViewInputs.ConfirmAction action)) {
            return;
        }
        this.inputAction = action;
        AdminUserDetailDto detail = action.detail();
        String resolvedUsername;
        if (detail != null) {
            targetUserId = detail.id();
            resolvedUsername = detail.username();
            resolvedEmail = detail.email();
        } else {
            targetUserId = parseUuidOrNull(action.userId());
            var mockUser = UserManagementFixtures.findUser(action.userId()).orElse(null);
            resolvedUsername = mockUser == null ? null : mockUser.username();
            resolvedEmail = mockUser == null ? null : mockUser.email();
        }

        Prompt prompt = promptFor(action.action());
        confirmationTitle.setText(prompt.title());
        account.setText(resolvedUsername == null ? "Không tìm thấy thông tin tài khoản" : "@" + resolvedUsername);
        accountId.setText("ID " + action.userId());
        consequences.setText(prompt.consequences());

        boolean reportedAccount = action.action() == Action.LOCK_REPORTED_USER;
        preservationNotice.setManaged(reportedAccount);
        preservationNotice.setVisible(reportedAccount);

        boolean showRecipient = action.action() == Action.RESET_PASSWORD && resolvedEmail != null;
        recipient.setText(showRecipient ? "Email nhận · " + resolvedEmail : "");
        recipient.setManaged(showRecipient);
        recipient.setVisible(showRecipient);

        if (confirmation.getParent() instanceof DialogPane pane) {
            Button submit = UserDialogButtons.install(pane, prompt.submitText(), prompt.destructive());
            boolean invalidTarget = resolvedUsername == null
                    || (managementService().isLiveBackend() && targetUserId == null);
            submit.disableProperty().bind(submitting.or(new SimpleBooleanProperty(invalidTarget)));
        }
    }

    @Override
    public void configureDialog(Dialog<ButtonType> dialog) {
        if (inputAction != null && inputAction.action() == Action.LOCK_REPORTED_USER) {
            dialog.initStyle(javafx.stage.StageStyle.UNDECORATED);
            dialog.setResizable(false);
            var pane = dialog.getDialogPane();
            pane.getStyleClass().add("spam-lock-confirm");
            pane.getStylesheets().add(ConfirmActionController.class.getResource(
                    "/com/chatsystem/admin/css/spam.css").toExternalForm());
            confirmation.setPrefWidth(600);
            confirmationTitle.setText("Xác nhận khóa tài khoản");
        }
        if (!managementService().isLiveBackend() || inputAction == null) {
            return;
        }
        DialogPane pane = dialog.getDialogPane();
        ButtonType submitType = pane.getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE)
                .findFirst()
                .orElse(ButtonType.OK);
        Button submitButton = (Button) pane.lookupButton(submitType);
        Button cancelButton = (Button) pane.lookupButton(pane.getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE)
                .findFirst()
                .orElse(ButtonType.CANCEL));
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

    private void submitLive(Dialog<ButtonType> dialog, ButtonType submitType) {
        clearError();
        if (targetUserId == null || inputAction == null) {
            showError("Không xác định được tài khoản mục tiêu.");
            return;
        }
        submitGuard.submit(
                () -> (inputAction.operation() == null
                        ? executeAction(inputAction.action(), targetUserId, resolvedEmail)
                        : inputAction.operation().get()).thenApply(value -> (Object) value),
                ignored -> {
                    if (inputAction.onConfirmed() != null) {
                        inputAction.onConfirmed().run();
                    }
                    dialog.setResult(submitType);
                    dialog.close();
                },
                this::showFailure
        );
    }

    private static CompletableFuture<?> executeAction(Action action, UUID userId, String email) {
        AdminUserManagementService service = managementService();
        return switch (action) {
            case LOCK_USER, LOCK_REPORTED_USER -> service.lockUser(userId);
            case UNLOCK_USER -> service.unlockUser(userId);
            case SOFT_DELETE_USER -> service.softDeleteUser(userId);
            case RESTORE_USER -> service.restoreUser(userId);
            case RESET_PASSWORD -> service.resetPassword(userId, new AdminResetPasswordRequest(email));
        };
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

    private static AdminUserManagementService managementService() {
        return AdminApplication.getServices().adminUserManagementService();
    }

    private static Prompt promptFor(Action action) {
        return switch (action) {
            case LOCK_USER -> new Prompt("Khóa tài khoản?", "Xác nhận khóa",
                    "Các phiên đang hoạt động sẽ bị thu hồi ngay khi khóa", true);
            case LOCK_REPORTED_USER -> new Prompt("Khóa tài khoản bị báo cáo?", "Xác nhận khóa",
                    "Các phiên đang hoạt động sẽ bị thu hồi ngay khi khóa", true);
            case UNLOCK_USER -> new Prompt("Mở khóa tài khoản?", "Xác nhận mở khóa",
                    "Người dùng có thể đăng nhập lại khi đủ điều kiện xác thực", false);
            case SOFT_DELETE_USER -> new Prompt("Xóa mềm tài khoản?", "Xóa mềm 30 ngày",
                    "Tài khoản sẽ ngừng nhận tin nhắn mới và bị thu hồi các phiên. Có thể khôi phục trong 30 ngày.", true);
            case RESTORE_USER -> new Prompt("Khôi phục tài khoản?", "Xác nhận khôi phục",
                    "Tài khoản trở về trạng thái trước khi xóa mềm", false);
            case RESET_PASSWORD -> new Prompt("Đặt lại mật khẩu?", "Xác nhận đặt lại",
                    "Mật khẩu tạm được gửi qua email và có hiệu lực 15 phút", false);
        };
    }

    private record Prompt(String title, String submitText, String consequences, boolean destructive) {
    }
}
