package com.chatsystem.user.controller.auth;

import com.chatsystem.common.crypto.E2eeBackupCrypto;
import com.chatsystem.common.dto.e2ee.E2eeModels.BackupStatus;
import com.chatsystem.desktop.client.ApiClientException;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.e2ee.E2eeClientService;
import com.chatsystem.user.navigation.UserViewInputs.E2eeKeySetup;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.VBox;

public final class KeySetupController implements ViewController {
    private static final PseudoClass ERROR = PseudoClass.getPseudoClass("error");
    @FXML private VBox choices, codeForm, confirmationGroup;
    @FXML private Label formTitle, formHelp, notice, backupInfo;
    @FXML private Button keySubmit, keyCreate, keyRestore, keyCancel;
    @FXML private TextField generatedCode;
    @FXML private PasswordField recoveryCode;
    @FXML private CheckBox savedCode;
    private ViewNavigator navigator;
    private E2eeClientService client;
    private BackupStatus status;
    private E2eeKeySetup mode;
    private long generation;
    private boolean busy;

    @FXML
    private void initialize() {
        notice.visibleProperty().bind(notice.textProperty().isNotEmpty());
        notice.managedProperty().bind(notice.visibleProperty());
        recoveryCode.textProperty().addListener((obs, before, value) -> updateSubmit());
        savedCode.selectedProperty().addListener((obs, before, value) -> updateSubmit());
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        this.navigator = navigator;
        long page = ++generation;
        var auth = UserApplication.getAuthService(navigator);
        var chat = UserApplication.getChatService();
        var requested = input instanceof E2eeKeySetup setup ? setup : null;
        client = null;
        status = null;
        busy = false;
        showMode(null);
        if (auth.isEmpty()) {
            backupInfo.setText("Xem trước ngoại tuyến • Không lưu dữ liệu");
            keyCreate.setDisable(false);
            keyRestore.setDisable(false);
            showMode(requested);
            return;
        }
        keyCreate.setDisable(true);
        keyRestore.setDisable(true);
        if (chat == null || chat.session() != auth.get().sessionStore() || !chat.session().isAuthenticated()) {
            backupInfo.setText("Không thể kiểm tra phiên thiết bị.");
            return;
        }
        client = chat.recovery();
        backupInfo.setText("Đang kiểm tra bản sao lưu…");
        client.status().whenComplete((result, error) -> Platform.runLater(() -> {
            if (generation != page) return;
            if (error != null) {
                backupInfo.setText("Không đọc được bản sao lưu. Hãy mở lại màn hình để thử lại.");
                return;
            }
            status = result;
            boolean exists = status.current() != null;
            keyCreate.setText(exists ? "Đổi mã" : "Thiết lập mã");
            keyCreate.setDisable(!status.trusted());
            keyRestore.setDisable(!exists);
            backupInfo.setText(describe(status));
            if (requested == E2eeKeySetup.SET_UP && status.trusted()) setup();
            if (requested == E2eeKeySetup.RECOVER && exists) restore();
        }));
    }

    static String describe(BackupStatus status) {
        var text = new StringBuilder(status.current() == null ? "Chưa thiết lập" :
                "Bản hiện hành: " + status.current().revision());
        if (!status.trusted()) text.append(" • Chờ xác nhận thiết bị");
        var date = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
        for (var old : status.replaced()) {
            text.append("\nBản ").append(old.revision()).append(" đã thay lúc ")
                    .append(date.format(old.replacedAt())).append(" • Giữ 30 ngày");
        }
        return text.toString();
    }

    @Override
    public void onLeave() {
        generation++;
        navigator = null;
        client = null;
        status = null;
        showMode(null);
    }

    @FXML private void setup() { showMode(E2eeKeySetup.SET_UP); }
    @FXML private void restore() { showMode(E2eeKeySetup.RECOVER); }

    @FXML
    private void cancel() {
        if (!busy && navigator != null && !navigator.goBack()) navigator.navigate(UserViews.CONVERSATIONS);
    }

    @FXML
    private void copyCode() {
        var content = new ClipboardContent();
        content.putString(generatedCode.getText());
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void showMode(E2eeKeySetup next) {
        mode = next;
        clearFields();
        feedback("", false);
        boolean setup = mode == E2eeKeySetup.SET_UP;
        boolean change = setup && status != null && status.current() != null;
        show(choices, mode == null);
        show(codeForm, mode != null);
        show(keySubmit, mode != null);
        show(confirmationGroup, setup);
        show(recoveryCode, !setup || change);
        recoveryCode.setPromptText(change ? "Nhập mã khôi phục hiện tại" : "Nhập hoặc dán mã khôi phục");
        formTitle.setText(!setup ? "Khôi phục bằng mã" : change ? "Đổi mã khôi phục" : "Thiết lập mã khôi phục");
        formHelp.setText(setup ? "Lưu mã mới ở nơi an toàn. Không gửi mã cho người khác."
                : "Nhập 32 ký tự 0–9, A–F. Có thể bỏ dấu gạch ngang.");
        keySubmit.setText(!setup ? "Khôi phục khóa" : change ? "Đổi mã" : "Lưu mã khôi phục");
        keyCancel.setText("Hủy");
        if (setup) generatedCode.setText(E2eeBackupCrypto.generateCode());
        updateSubmit();
    }

    private void updateSubmit() {
        keySubmit.setDisable(busy || mode == null
                || (recoveryCode.isVisible() && !E2eeBackupCrypto.validCode(recoveryCode.getText()))
                || (mode == E2eeKeySetup.SET_UP && (!savedCode.isSelected() || generatedCode.getText().isEmpty())));
    }

    @FXML
    private void submit() {
        if (keySubmit.isDisabled()) return;
        boolean setup = mode == E2eeKeySetup.SET_UP;
        if (client == null) {
            finish("Xem trước ngoại tuyến • Không lưu dữ liệu");
            return;
        }
        long page = generation;
        busy = true;
        codeForm.setDisable(true);
        feedback("Đang xử lý…", false);
        CompletableFuture<Boolean> operation = setup
                ? client.saveBackup(status, recoveryCode.getText(), generatedCode.getText()).thenApply(ignored -> true)
                : client.restoreBackup(recoveryCode.getText());
        operation.whenComplete((complete, error) -> Platform.runLater(() -> {
            if (generation != page) return;
            busy = false;
            codeForm.setDisable(false);
            if (error != null) {
                recoveryCode.clear();
                Throwable cause = error;
                while (cause instanceof CompletionException && cause.getCause() != null) cause = cause.getCause();
                feedback(cause instanceof ApiClientException || cause instanceof IllegalArgumentException
                        || cause instanceof IllegalStateException ? cause.getMessage() : "Không thể đồng bộ khóa. Vui lòng thử lại.", true);
                updateSubmit();
                return;
            }
            finish(setup ? "Đã lưu bản sao lưu mã hóa." : complete
                    ? "Đã khôi phục khóa thành công." : "Đã mở khóa thiết bị. Một số nhóm vẫn đang chờ khóa.");
        }));
    }

    private void finish(String message) {
        mode = null;
        clearFields();
        backupInfo.setText("");
        formHelp.setText("");
        show(confirmationGroup, false);
        show(recoveryCode, false);
        show(keySubmit, false);
        keyCancel.setText("Quay lại");
        feedback(message, false);
        updateSubmit();
    }

    private void clearFields() {
        codeForm.setDisable(false);
        recoveryCode.clear();
        generatedCode.clear();
        savedCode.setSelected(false);
    }

    private void feedback(String message, boolean error) {
        notice.setText(message);
        notice.pseudoClassStateChanged(ERROR, error);
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }
}
