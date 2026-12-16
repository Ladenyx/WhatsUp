package com.chatsystem.user.controller.report;

import com.chatsystem.desktop.navigation.DialogViewController;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.service.SpamReportService;
import com.chatsystem.user.service.HttpSpamReportService;
import com.chatsystem.desktop.client.RestApiClient;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.user.service.model.ReportMessageItem;
import com.chatsystem.user.service.model.ReportPreparation;
import com.chatsystem.user.service.model.ReportReceipt;
import com.chatsystem.user.service.model.TargetUserOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.StageStyle;
import javafx.stage.Window;

/**
 * Controller for User Spam Reporting dialog (U-DLG-04 / P1 / REPORT-GROUP).
 */
public final class SpamReportController implements DialogViewController {
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid");
    private static final int MAX_SELECTED_MESSAGES = 20;

    public record ReportContext(String conversationId, String conversationTitle,
                                com.chatsystem.user.messaging.ConversationCatalog localCatalog,
                                List<String> preselectedMessageIds) implements ViewInput {
        public ReportContext {
            preselectedMessageIds = preselectedMessageIds == null ? List.of() : List.copyOf(preselectedMessageIds);
        }

        public ReportContext(String conversationId, String conversationTitle) {
            this(conversationId, conversationTitle, null, List.of());
        }

        public ReportContext(String conversationId, String conversationTitle,
                             com.chatsystem.user.messaging.ConversationCatalog localCatalog) {
            this(conversationId, conversationTitle, localCatalog, List.of());
        }
    }

    // STEP 1 Controls
    @FXML private StackPane reportRoot;
    @FXML private HBox pickActions;
    @FXML private HBox previewActions;
    @FXML private VBox pickPane;
    @FXML private VBox targetUserSection;
    @FXML private VBox messagesSection;
    @FXML private VBox reasonSection;
    @FXML private Label pickContextNotice;
    @FXML private Label pickHeading;
    @FXML private Button pickCloseButton;
    @FXML private Label pickDescription;
    @FXML private ComboBox<TargetUserOption> targetUserCombo;
    @FXML private TextField reasonField;
    @FXML private Label messagesSectionTitle;
    @FXML private Label selectionCountLabel;
    @FXML private ScrollPane messagesScroll;
    @FXML private VBox messagesList;
    @FXML private HBox pickFeedbackBox;
    @FXML private Label pickFeedback;
    @FXML private Button pickCancelButton;
    @FXML private Button previewButton;

    // STEP 2 Controls
    @FXML private VBox previewPane;
    @FXML private Label previewHeading;
    @FXML private Button previewCloseButton;
    @FXML private Label previewTargetValue;
    @FXML private Label previewReasonValue;
    @FXML private Label previewConsentNotice;
    @FXML private Label previewCountMeta;
    @FXML private ScrollPane evidenceScroll;
    @FXML private VBox evidenceList;
    @FXML private Button editPickButton;
    @FXML private Button submitReportButton;

    // STEP 3 Controls
    @FXML private VBox acceptedPane;
    @FXML private Button acceptedCloseTopButton;
    @FXML private Label receiptIdLabel;
    @FXML private Button acceptedDoneButton;

    @FXML private VBox statusPane;
    @FXML private Label statusHeading;
    @FXML private Label statusMessage;
    @FXML private Button statusCloseButton;
    @FXML private Button statusSecondaryButton;
    @FXML private Button statusPrimaryButton;

    private VBox activePane;
    private boolean groupConversation;
    private final Set<String> selectedMessageIds = new LinkedHashSet<>();
    private List<String> preselectedIds = List.of();
    private ViewNavigator navigator;
    private SpamReportService service;
    private SubmitActionGuard submitGuard;
    private ReportContext context;
    private ReportPreparation currentPreparation;
    private Dialog<ButtonType> currentDialog;
    private Dialog<ButtonType> confirmDialog;
    private Node pendingScrollTarget;

    public static void open(ViewNavigator navigator, String conversationId, String conversationTitle) {
        String id = conversationId != null ? conversationId : "";
        navigator.showModal(UserViews.REPORT_SPAM, new UserViewInputs.ReportSpam(id, List.of()), true);
    }

    @FXML
    private void initialize() {
        for (Node node : List.of(pickDescription, pickFeedback)) {
            node.managedProperty().bind(node.visibleProperty());
        }
        pickFeedbackBox.visibleProperty().bind(pickFeedback.visibleProperty());
        pickFeedbackBox.managedProperty().bind(pickFeedback.visibleProperty());

        targetUserCombo.setCellFactory(list -> createTargetUserCell());
        targetUserCombo.setButtonCell(createTargetUserCell());
        targetUserCombo.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (context != null && service != null) {
                loadMessagesForTargetUser(newVal != null ? newVal.id() : null);
            }
        });

        reasonField.textProperty().addListener((obs, oldText, newText) -> {
            reasonField.pseudoClassStateChanged(INVALID, false);
            if (pickFeedback.isVisible()) {
                pickFeedback.setVisible(false);
                resizeDialog();
            }
        });
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        this.navigator = navigator;
        if (input instanceof ReportContext explicitContext) {
            preselectedIds = explicitContext.preselectedMessageIds();
            context = explicitContext;
        } else if (input instanceof UserViewInputs.ReportSpam reportInput) {
            preselectedIds = reportInput.selectedMessageIds();
            String id = reportInput.conversationId();
            String title = UserViews.CONVERSATIONS_DATA.conversations().stream()
                    .filter(chat -> chat.id().equals(id))
                    .map(chat -> chat.title())
                    .findFirst()
                    .orElse("Hội thoại");
            context = new ReportContext(id, title);
        } else if (navigator.getRoot().getProperties().get(ReportContext.class) instanceof ReportContext rc) {
            preselectedIds = rc.preselectedMessageIds();
            context = rc;
        } else {
            preselectedIds = List.of();
            context = new ReportContext("conv-group-java", "Nhóm Java");
        }

        var auth = UserApplication.getAuthService(navigator);
        service = auth.filter(a -> a.sessionStore().isAuthenticated())
                .<SpamReportService>map(a -> new HttpSpamReportService(
                        new RestApiClient(a.config(), a.sessionStore()),
                        a.sessionStore(), context.localCatalog() == null ? UserViews.CONVERSATIONS_DATA : context.localCatalog()))
                .orElseGet(UserApplication::getSpamReportService);
        submitGuard = new SubmitActionGuard(
                () -> auth.map(a -> a.sessionStore().sessionToken().orElse("")).orElse("preview"),
                busy -> {
                    submitReportButton.setDisable(busy);
                    editPickButton.setDisable(busy);
                    if (busy) {
                        showStatus("Đang gửi báo cáo", "Đang chờ server xác nhận gói bằng chứng bạn đã đồng ý chia sẻ.",
                                "Đang gửi…", null);
                        statusPrimaryButton.setDisable(true);
                    }
                });
        String title = context.conversationTitle() != null && !context.conversationTitle().isBlank()
                ? context.conversationTitle() : "Hội thoại";
        var catalog = context.localCatalog() == null ? UserViews.CONVERSATIONS_DATA : context.localCatalog();
        groupConversation = catalog.conversations().stream().anyMatch(chat -> chat.id().equals(context.conversationId())
                && chat.kind() == com.chatsystem.desktop.mock.model.MockConversation.Kind.GROUP);
        reportRoot.getStyleClass().remove("report-group");
        if (groupConversation) reportRoot.getStyleClass().add("report-group");
        pickActions.setSpacing(groupConversation ? 8 : 12);
        previewActions.setSpacing(groupConversation ? 8 : 12);
        for (Button button : List.of(pickCancelButton, previewButton, editPickButton, submitReportButton)) {
            HBox.setHgrow(button, groupConversation ? Priority.ALWAYS : Priority.NEVER);
        }
        targetUserSection.setVisible(groupConversation);
        targetUserSection.setManaged(groupConversation);
        pickContextNotice.setVisible(!groupConversation);
        pickContextNotice.setManaged(!groupConversation);
        // Figma puts the reason before the message list only in the group form.
        pickPane.getChildren().remove(reasonSection);
        pickPane.getChildren().add(pickPane.getChildren().indexOf(messagesSection) + (groupConversation ? 0 : 1), reasonSection);
        pickHeading.setText("Báo cáo " + title);
        previewHeading.setText(groupConversation ? "Xem trước báo cáo — " + title : "Xem trước báo cáo");
        previewPane.getChildren().remove(previewConsentNotice);
        previewPane.getChildren().add(previewPane.getChildren().indexOf(evidenceScroll) + (groupConversation ? 0 : 1), previewConsentNotice);

        currentPreparation = null;
        pendingScrollTarget = null;
        reasonField.clear();
        pickFeedback.setVisible(false);
        reasonField.pseudoClassStateChanged(INVALID, false);
        messagesScroll.pseudoClassStateChanged(INVALID, false);
        try {
            setupTargetUsers();
        } catch (IllegalArgumentException ex) {
            targetUserCombo.getItems().clear();
            messagesList.getChildren().clear();
            pickFeedback.setText(ex.getMessage());
            pickFeedback.setVisible(true);
        }
        showStep(pickPane);
    }

    @Override
    public void configureDialog(Dialog<ButtonType> dialog) {
        this.currentDialog = dialog;
        dialog.initStyle(StageStyle.TRANSPARENT);
        dialog.setResizable(false);
        dialog.setTitle(pickHeading.getText());

        var pane = dialog.getDialogPane();
        pane.getStyleClass().add("chat-report-dialog");
        for (String file : List.of("chat-tokens.css", "chat.css", "report.css")) {
            String sheet = UserApplication.class.getResource("/com/chatsystem/user/css/" + file).toExternalForm();
            if (!pane.getStylesheets().contains(sheet)) {
                pane.getStylesheets().add(sheet);
            }
        }

        var buttonBar = pane.lookup(".button-bar");
        if (buttonBar != null) {
            buttonBar.setVisible(false);
            buttonBar.setManaged(false);
        }

        pickCloseButton.setOnAction(event -> dialog.close());
        pickCancelButton.setOnAction(event -> dialog.close());
        previewCloseButton.setOnAction(event -> dialog.close());
        acceptedCloseTopButton.setOnAction(event -> dialog.close());
        acceptedDoneButton.setOnAction(event -> dialog.close());
        statusCloseButton.setOnAction(event -> dialog.close());
        statusSecondaryButton.setOnAction(event -> dialog.close());

        previewButton.setOnAction(event -> onPreviewEvidence());
        editPickButton.setOnAction(event -> showStep(pickPane));
        submitReportButton.setOnAction(event -> confirmSubmitReport());

        dialog.setOnShown(event -> {
            pane.getScene().setFill(javafx.scene.paint.Color.TRANSPARENT);
            pane.applyCss();
            pane.layout();
            if (pane.getScene() != null && pane.getScene().getWindow() != null) {
                pane.getScene().getWindow().sizeToScene();
            }
            if (pendingScrollTarget != null) {
                scrollToExcerpt(pendingScrollTarget);
                pendingScrollTarget = null;
            }
        });
        resizeDialog();
    }

    @Override
    public void onLeave() {
        if (submitGuard != null) { submitGuard.close(); submitGuard = null; }
        currentPreparation = null;
        if (confirmDialog != null) {
            confirmDialog.close();
            confirmDialog = null;
        }
        messagesList.getChildren().clear();
        evidenceList.getChildren().clear();
        selectedMessageIds.clear();
        currentDialog = null;
        service = null;
        context = null;
        navigator = null;
    }

    private static ListCell<TargetUserOption> createTargetUserCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(TargetUserOption item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    setText(item.displayName());
                    setGraphic(null);
                }
            }
        };
    }

    private void setupTargetUsers() {
        targetUserCombo.getItems().clear();
        List<TargetUserOption> options = service.getTargetUserOptions(context.conversationId());
        targetUserCombo.getItems().addAll(options);
        if (!options.isEmpty()) {
            var preferredTargetId = service.resolveTargetUserId(context.conversationId(), preselectedIds);
            TargetUserOption initial = preferredTargetId
                    .flatMap(id -> options.stream().filter(opt -> opt.id().equals(id)).findFirst())
                    .orElse(options.getFirst());
            targetUserCombo.getSelectionModel().select(initial);
        } else {
            loadMessagesForTargetUser(null);
        }
    }

    private void loadMessagesForTargetUser(String targetUserId) {
        var target = targetUserCombo.getValue();
        if (target != null) {
            pickHeading.setText(groupConversation ? "Báo cáo spam — " + context.conversationTitle() : "Báo cáo " + target.displayName());
            pickDescription.setText(groupConversation ? "Chọn tài khoản đích và tin của người đó trong cùng nhóm."
                    : "Chọn tin của " + target.displayName() + " trong đoạn chat này");
        }
        selectedMessageIds.clear();
        messagesList.getChildren().clear();
        messagesScroll.pseudoClassStateChanged(INVALID, false);
        if (pickFeedback.isVisible()) {
            pickFeedback.setVisible(false);
            resizeDialog();
        }

        if (targetUserId == null || targetUserId.isBlank()) {
            Label empty = new Label("Không có tin nhắn hợp lệ để báo cáo");
            empty.getStyleClass().add("chat-caption");
            empty.setWrapText(true);
            messagesList.getChildren().add(empty);
            updateSelectionCounter();
            return;
        }
        List<ReportMessageItem> messages = service.getEligibleMessages(context.conversationId(), targetUserId);
        boolean hasPreselectedMatch = !preselectedIds.isEmpty()
                && messages.stream().anyMatch(msg -> preselectedIds.contains(msg.id()));
        HBox firstSelectedCard = null;
        for (int i = 0; i < messages.size(); i++) {
            ReportMessageItem msg = messages.get(i);
            boolean initiallySelected = hasPreselectedMatch
                    ? preselectedIds.contains(msg.id())
                    : (i == 0);
            if (initiallySelected) {
                selectedMessageIds.add(msg.id());
            }
            HBox card = createMessageExcerptRow(msg, initiallySelected);
            if (initiallySelected && firstSelectedCard == null) {
                firstSelectedCard = card;
            }
            messagesList.getChildren().add(card);
        }
        if (hasPreselectedMatch) {
            preselectedIds = List.of();
        }
        if (messages.isEmpty()) {
            Label empty = new Label("Không có tin nhắn hợp lệ từ thành viên này");
            empty.getStyleClass().add("chat-caption");
            empty.setWrapText(true);
            messagesList.getChildren().add(empty);
        }
        if (firstSelectedCard != null && hasPreselectedMatch) {
            final HBox targetCard = firstSelectedCard;
            pendingScrollTarget = targetCard;
            Platform.runLater(() -> scrollToExcerpt(targetCard));
        } else {
            messagesScroll.setVvalue(0);
        }
        updateSelectionCounter();
    }

    private void scrollToExcerpt(Node card) {
        messagesScroll.applyCss();
        messagesScroll.layout();
        messagesList.applyCss();
        messagesList.layout();
        double viewportHeight = messagesScroll.getViewportBounds().getHeight();
        double contentHeight = messagesList.getBoundsInLocal().getHeight();
        double scrollable = contentHeight - viewportHeight;
        if (scrollable > 0) {
            double targetY = card.getBoundsInParent().getMinY() - viewportHeight * 0.25;
            messagesScroll.setVvalue(Math.clamp(targetY / scrollable, 0.0, 1.0));
        } else {
            messagesScroll.setVvalue(0);
        }
    }

    private void updateSelectionCounter() {
        int count = selectedMessageIds.size();
        selectionCountLabel.setText(count + " / " + MAX_SELECTED_MESSAGES + " đã chọn");
        boolean overLimit = count > MAX_SELECTED_MESSAGES;
        selectionCountLabel.setVisible(overLimit);
        selectionCountLabel.setManaged(overLimit);
        messagesList.setAccessibleText(count + " / " + MAX_SELECTED_MESSAGES + " đã chọn");
        if (overLimit && !selectionCountLabel.getStyleClass().contains("is-over-limit")) {
            selectionCountLabel.getStyleClass().add("is-over-limit");
        } else if (!overLimit) {
            selectionCountLabel.getStyleClass().remove("is-over-limit");
        }
        if (count >= 1 && !overLimit) {
            messagesScroll.pseudoClassStateChanged(INVALID, false);
        }
    }

    private HBox createMessageExcerptRow(ReportMessageItem item, boolean initiallyChecked) {
        CheckBox checkBox = new CheckBox();
        checkBox.setSelected(initiallyChecked);
        checkBox.setAccessibleText("Chọn tin nhắn của " + item.senderName());

        VBox detailsBox = buildDetailsBox(item.senderName(), item.formattedTime(), item.content());
        Label classification = new Label("Tin được báo cáo");
        classification.getStyleClass().add("report-classification");
        detailsBox.getChildren().add(1, classification);

        HBox card = new HBox(12, checkBox, detailsBox);
        card.getStyleClass().addAll("chat-report-excerpt-card", "is-selectable");
        card.pseudoClassStateChanged(SELECTED, initiallyChecked);

        checkBox.setOnAction(event -> {
            boolean checked = checkBox.isSelected();
            if (checked) {
                selectedMessageIds.add(item.id());
            } else {
                selectedMessageIds.remove(item.id());
            }
            card.pseudoClassStateChanged(SELECTED, checked);
            updateSelectionCounter();
            if (pickFeedback.isVisible()) {
                pickFeedback.setVisible(false);
                resizeDialog();
            }
        });
        card.setOnMouseClicked(event -> {
            for (Node node = event.getTarget() instanceof Node n ? n : null;
                 node != null && node != card;
                 node = node.getParent()) {
                if (node == checkBox) {
                    return;
                }
            }
            checkBox.fire();
        });
        return card;
    }

    private void onPreviewEvidence() {
        reasonField.pseudoClassStateChanged(INVALID, false);
        messagesScroll.pseudoClassStateChanged(INVALID, false);

        TargetUserOption target = targetUserCombo.getValue();
        String targetId = target != null ? target.id() : "";
        String targetName = target != null ? target.displayName() : "Tài khoản";
        String reason = reasonField.getText();

        try {
            currentPreparation = service.prepareReport(
                    context.conversationId(),
                    context.conversationTitle(),
                    targetId,
                    targetName,
                    reason,
                    selectedMessageIds);

            pickFeedback.setVisible(false);
            previewTargetValue.setText("Tài khoản: " + currentPreparation.targetUserName()
                    + " · Đoạn chat: " + currentPreparation.conversationTitle());
            previewReasonValue.setText("Lý do: " + currentPreparation.reason());
            previewCountMeta.setText(currentPreparation.selectedCount() + " tin được báo cáo · "
                    + currentPreparation.contextCount() + " tin ngữ cảnh · Trùng " + currentPreparation.intersectionCount()
                    + " · Tổng " + currentPreparation.totalUniqueCount() + " tin");
            previewConsentNotice.setText("Toàn bộ " + currentPreparation.totalUniqueCount()
                    + " tin và lý do trên sẽ được gửi dưới dạng bản rõ tới server để Admin hệ thống xem xét, kể cả từ nhóm E2EE.");

            evidenceList.getChildren().clear();
            for (var item : currentPreparation.evidence()) {
                var detail = buildDetailsBox(item.senderName(), item.formattedTime(), item.content());
                Label classification = new Label(item.classification());
                classification.getStyleClass().add("report-classification");
                detail.getChildren().add(1, classification);
                HBox card = new HBox(detail);
                card.getStyleClass().addAll("chat-report-excerpt-card", "is-readonly");
                evidenceList.getChildren().add(card);
            }
            evidenceScroll.setVvalue(0);
            showStep(previewPane);
        } catch (IllegalArgumentException ex) {
            boolean invalidReason = reason == null || reason.isBlank();
            boolean invalidSelection = selectedMessageIds.isEmpty()
                    || selectedMessageIds.size() > MAX_SELECTED_MESSAGES;
            reasonField.pseudoClassStateChanged(INVALID, invalidReason);
            messagesScroll.pseudoClassStateChanged(INVALID, invalidSelection);
            pickFeedback.setText(ex.getMessage());
            pickFeedback.setVisible(true);
            if (invalidReason) {
                reasonField.requestFocus();
            }
            resizeDialog();
        }
    }

    private static VBox buildDetailsBox(String sender, String formattedTime, String content) {
        Label senderLabel = new Label(sender);
        senderLabel.getStyleClass().add("report-sender");
        senderLabel.setMinWidth(0);
        senderLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(senderLabel, Priority.ALWAYS);

        Label timeLabel = new Label(formattedTime.length() > 5 ? formattedTime.substring(formattedTime.length() - 5) : formattedTime);
        timeLabel.getStyleClass().add("report-time");
        timeLabel.setMinWidth(Region.USE_PREF_SIZE);

        HBox headerRow = new HBox(8, senderLabel, timeLabel);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        Label contentLabel = new Label(content);
        contentLabel.getStyleClass().add("chat-report-content");
        contentLabel.setWrapText(true);

        VBox detailsBox = new VBox(4, headerRow, contentLabel);
        detailsBox.setAlignment(Pos.CENTER_LEFT);
        detailsBox.setMinWidth(0);
        HBox.setHgrow(detailsBox, Priority.ALWAYS);
        return detailsBox;
    }

    private void confirmSubmitReport() {
        if (currentPreparation == null) {
            return;
        }
        if (confirmDialog != null) {
            confirmDialog.close();
            confirmDialog = null;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        Window owner = currentDialog != null && currentDialog.getDialogPane().getScene() != null
                ? currentDialog.getDialogPane().getScene().getWindow()
                : null;
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.initStyle(StageStyle.UNDECORATED);
        dialog.setTitle("Xác nhận gửi báo cáo?");

        var pane = dialog.getDialogPane();
        pane.setId("reportConfirmDialog");
        pane.getStyleClass().add("chat-report-confirm");
        pane.setPrefWidth(600);

        Label title = new Label("Xác nhận gửi báo cáo?");
        title.setId("reportConfirmTitle");
        title.getStyleClass().add("chat-report-confirm-title");
        title.setWrapText(true);

        Label detail = new Label("Gửi báo cáo spam đối với " + currentPreparation.targetUserName()
                + " kèm " + currentPreparation.selectedCount()
                + " tin nhắn đã chọn để quản trị viên hệ thống xem xét?");
        detail.getStyleClass().add("chat-report-confirm-detail");
        detail.setWrapText(true);
        pane.setContent(new VBox(8, title, detail));

        ButtonType cancelType = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirmType = new ButtonType("Xác nhận", ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(cancelType, confirmType);

        Button cancelButton = (Button) pane.lookupButton(cancelType);
        Button confirmButton = (Button) pane.lookupButton(confirmType);
        ButtonBar.setButtonUniformSize(cancelButton, false);
        ButtonBar.setButtonUniformSize(confirmButton, false);
        cancelButton.setId("reportConfirmCancel");
        cancelButton.getStyleClass().add("chat-dialog-cancel");
        cancelButton.setDefaultButton(true);
        confirmButton.setId("reportConfirmSubmit");
        confirmButton.getStyleClass().add("chat-primary");
        confirmButton.setDefaultButton(false);

        if (navigator != null) {
            navigator.themes().apply(pane);
        }
        for (String file : List.of("chat-tokens.css", "chat.css", "report.css")) {
            String sheet = UserApplication.class.getResource("/com/chatsystem/user/css/" + file).toExternalForm();
            if (!pane.getStylesheets().contains(sheet)) {
                pane.getStylesheets().add(sheet);
            }
        }

        dialog.setOnHidden(event -> {
            if (confirmDialog == dialog) {
                confirmDialog = null;
            }
            if (dialog.getResult() == confirmType) {
                executeSubmitReport();
            }
        });
        confirmDialog = dialog;
        dialog.show();
        cancelButton.requestFocus();
    }

    private void executeSubmitReport() {
        if (currentPreparation == null) {
            return;
        }
        var confirmed = currentPreparation;
        submitGuard.submit(() -> service.submitReportAsync(confirmed), receipt -> {
            if (currentPreparation != confirmed) return;

            receiptIdLabel.setText("Mã hồ sơ: " + receipt.reportId() + ". Tiếp nhận: " + receipt.timestamp() + ".");
            showStep(acceptedPane);
        }, failure -> {
            if (failure.cause() instanceof IllegalArgumentException invalid) {
                showStep(pickPane);
                pickFeedback.setText(invalid.getMessage());
                pickFeedback.setVisible(true);
                resizeDialog();
            } else if (failure.isSessionExpired()) {
                showStatus("Không thể gửi báo cáo", failure.message(), "Đăng nhập lại", () -> {
                    var navigation = navigator;
                    currentDialog.close();
                    if (navigation != null) navigation.reset(UserViews.SIGN_IN);
                });
            } else if (failure.isPermissionDenied()) {
                showStatus("Không thể gửi báo cáo", failure.message(), "Đóng", () -> currentDialog.close());
                statusSecondaryButton.setVisible(false);
                statusSecondaryButton.setManaged(false);
            } else if (failure.httpStatus() == 0 || failure.httpStatus() >= 500) {
                showStatus("Chưa xác nhận được báo cáo",
                        "Yêu cầu có thể đã được tiếp nhận. Kiểm tra kết quả trước khi gửi lại.",
                        "Thử lại", this::executeSubmitReport);
            } else {
                showStep(pickPane);
                pickFeedback.setText(failure.message());
                pickFeedback.setVisible(true);
                resizeDialog();
            }
        });
    }

    private void showStatus(String title, String message, String action, Runnable handler) {
        statusHeading.setText(title);
        statusMessage.setText(message);
        statusPrimaryButton.setText(action);
        statusPrimaryButton.setDisable(handler == null);
        statusPrimaryButton.setOnAction(event -> { if (handler != null) handler.run(); });
        statusSecondaryButton.setVisible(handler != null);
        statusSecondaryButton.setManaged(handler != null);
        showStep(statusPane);
    }

    private void showStep(VBox active) {
        activePane = active;
        for (VBox pane : List.of(pickPane, previewPane, acceptedPane, statusPane)) {
            pane.setVisible(pane == active);
            pane.setManaged(pane == active);
        }

        active.requestFocus();

        if (currentDialog != null) {
            String title = (active == pickPane) ? pickHeading.getText()
                    : (active == previewPane) ? previewHeading.getText()
                    : "Báo cáo đã được tiếp nhận";
            currentDialog.setTitle(title);
            resizeDialog();
        }
    }

    private void resizeDialog() {
        if (currentDialog == null) return;
        Platform.runLater(() -> {
            if (currentDialog == null || activePane == null) return;
            var pane = currentDialog.getDialogPane();
            Window owner = currentDialog.getOwner();
            double width = activePane == previewPane && !groupConversation ? 680 : 600;
            if (owner != null) width = Math.min(width, Math.max(400, owner.getWidth() - 48));
            activePane.setPrefWidth(width);
            activePane.setMinWidth(width);
            activePane.setMaxWidth(width);
            pane.applyCss();
            double availableHeight = owner == null ? 800 : Math.max(400, owner.getHeight() - 64);
            double contentWidth = width - 50;
            ScrollPane contentScroll = activePane == pickPane ? messagesScroll
                    : activePane == previewPane ? evidenceScroll : null;
            if (contentScroll != null) {
                Region content = activePane == pickPane ? messagesList : evidenceList;
                double naturalHeight = content.prefHeight(contentWidth);
                contentScroll.setPrefHeight(0);
                double chromeHeight = activePane.prefHeight(width);
                contentScroll.setPrefHeight(Math.min(Math.max(48, naturalHeight),
                        Math.max(48, availableHeight - chromeHeight)));
            }
            pane.layout();
            if (pane.getScene() != null && pane.getScene().getWindow() != null) {
                Window window = pane.getScene().getWindow();
                window.sizeToScene();
                if (owner != null) {
                    window.setX(owner.getX() + owner.getWidth() - window.getWidth() - 24);
                    window.setY(owner.getY() + Math.max(24, (owner.getHeight() - window.getHeight()) / 2));
                }
            }
        });
    }
}
