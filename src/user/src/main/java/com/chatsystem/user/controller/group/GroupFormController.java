package com.chatsystem.user.controller.group;

import com.chatsystem.desktop.mock.model.MockGroup;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.DialogViewController;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserViews;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.navigation.UserViewInputs;
import com.chatsystem.user.service.UserChatService;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.desktop.async.LoadFailure;
import com.chatsystem.desktop.async.UiTaskScope;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Platform;
import com.chatsystem.user.control.ConversationAvatar;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import javafx.beans.binding.Bindings;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

public final class GroupFormController implements DialogViewController {
    public enum Mode { CREATE, ADD, RENAME, SUCCESSOR }

    public record Input(Mode mode, String conversationId, Consumer<GroupDetailDto> onSaved) implements ViewInput {
        public Input(Mode mode, String conversationId) { this(mode, conversationId, group -> {}); }
    }

    @FXML private Label heading;
    @FXML private Button closeButton;
    @FXML private Label description;
    @FXML private VBox nameSection;
    @FXML private TextField groupNameField;
    @FXML private VBox picker;
    @FXML private Label selectionSummary;
    @FXML private StackPane searchSection;
    @FXML private TextField memberSearchField;
    @FXML private ScrollPane candidateScroll;
    @FXML private VBox candidates;
    @FXML private Label footnote;
    @FXML private Label errorLabel;

    private final ToggleGroup successorChoices = new ToggleGroup();
    private final Set<String> selectedUserIds = new LinkedHashSet<>();
    private final Map<String, MockUser> usersById = new LinkedHashMap<>();
    private List<MockUser> allCandidates = List.of();
    private Mode mode;
    private String conversationId = "";
    private Button submitButton;
    private UserChatService liveService;
    private UiTaskScope liveTasks;
    private List<GroupDetailDto.Candidate> liveCandidates = List.of();
    private GroupDetailDto liveGroup;
    private UUID creationId;
    private Consumer<GroupDetailDto> onSaved;
    private boolean liveActive;
    private boolean liveLoading;
    private boolean liveBusy;
    private List<String> pendingPreselectedIds = List.of();

    @FXML
    private void initialize() {
        for (Node node : List.of(nameSection, picker, searchSection, description, footnote, errorLabel)) {
            node.managedProperty().bind(node.visibleProperty());
        }
        setLiveError("");
        groupNameField.textProperty().addListener((observable, oldText, newText) -> updateFormState());
        memberSearchField.textProperty().addListener((observable, oldText, query) -> renderCandidates(query));
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view, ViewInput input) {
        var settings = input instanceof Input context ? context
                : new Input(view.equals(UserViews.ASSIGN_SUCCESSOR_ADMIN) ? Mode.SUCCESSOR : Mode.CREATE, "");
        pendingPreselectedIds = input instanceof UserViewInputs.CreateGroup createGroup
                ? createGroup.preselectedUserIds()
                : List.of();
        mode = settings.mode();
        conversationId = settings.conversationId() == null ? "" : settings.conversationId();
        setLiveError("");
        heading.setText(switch (mode) {
            case CREATE -> "Tạo nhóm mới";
            case ADD -> "Thêm thành viên";
            case RENAME -> "Đổi tên nhóm";
            case SUCCESSOR -> "Chọn Admin kế nhiệm";
        });

        if (UserApplication.isLiveMode()) {
            enterLive(settings);
            return;
        }

        var catalog = UserViews.CONVERSATIONS_DATA;
        var conversation = catalog.conversations().stream()
                .filter(chat -> chat.id().equals(settings.conversationId())).findFirst();
        String title = conversation.map(chat -> chat.title()).orElse("");

        selectedUserIds.clear();
        usersById.clear();
        submitButton = null;

        groupNameField.setText(mode == Mode.RENAME ? title : "");
        nameSection.setVisible(mode == Mode.CREATE || mode == Mode.RENAME);
        picker.setVisible(mode != Mode.RENAME);
        searchSection.setVisible(mode == Mode.CREATE || mode == Mode.ADD);

        switch (mode) {
            case CREATE -> {
                description.setText("");
                footnote.setText("Nhóm chat được bảo vệ bằng mã hóa đầu cuối (E2EE)");
            }
            case ADD -> {
                description.setText(title);
                footnote.setText("Chỉ hiển thị bạn bè chưa thuộc nhóm");
            }
            case RENAME -> {
                description.setText("Tên nhóm mới sẽ hiển thị với tất cả thành viên");
                footnote.setText("");
            }
            case SUCCESSOR -> {
                description.setText((title.isBlank() ? "" : title + " · ")
                        + "Chọn một thành viên để bàn giao quyền Admin");
                footnote.setText("Quyền Admin sẽ được chuyển giao ngay sau khi xác nhận");
            }
        }
        description.setVisible(!description.getText().isBlank());
        footnote.setVisible(!footnote.getText().isBlank());

        List<String> members = mode == Mode.SUCCESSOR && !catalog.groupMembers(conversationId).isEmpty()
                ? catalog.groupMembers(conversationId).stream().map(MockGroup.Member::userId).toList()
                : conversation.map(chat -> chat.participantIds()).orElse(List.of());
        List<String> available = mode == Mode.SUCCESSOR ? members : catalog.conversations().stream()
                .flatMap(chat -> chat.participantIds().stream()).distinct().filter(id -> !members.contains(id)).toList();
        allCandidates = available.stream()
                .filter(id -> !catalog.currentUserId().equals(id))
                .map(catalog::user)
                .filter(user -> mode != Mode.SUCCESSOR || user.status() == MockUser.Status.ACTIVE)
                .toList();
        for (MockUser user : allCandidates) {
            usersById.put(user.id(), user);
        }
        if (!pendingPreselectedIds.isEmpty()) {
            pendingPreselectedIds.stream().filter(usersById::containsKey).forEach(selectedUserIds::add);
            pendingPreselectedIds = List.of();
        }
        int visibleRows = Math.clamp(allCandidates.size(), 1, 3);
        candidateScroll.setPrefViewportHeight(visibleRows * 56.0 + (visibleRows - 1) * 8.0);

        renderCandidates("");
        updateFormState();
    }

    private void renderCandidates(String query) {
        if (liveService != null) { renderLiveCandidates(query); return; }
        String filter = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        var rows = allCandidates.stream()
                .filter(user -> user.fullName().toLowerCase(Locale.ROOT).contains(filter)
                        || user.username().toLowerCase(Locale.ROOT).contains(filter))
                .map(this::candidate)
                .toList();
        if (rows.isEmpty()) {
            var empty = new Label("Không tìm thấy thành viên phù hợp");
            empty.getStyleClass().add("chat-caption");
            empty.setWrapText(true);
            candidates.getChildren().setAll(empty);
        } else {
            candidates.getChildren().setAll(rows);
        }
    }

    private ButtonBase candidate(MockUser user) {
        Label badge = new Label(ConversationAvatar.initials(user.fullName()));
        badge.getStyleClass().add("chat-info-member-avatar");

        Label name = new Label(user.fullName());
        name.getStyleClass().add("chat-result-title");
        name.setTextOverrun(OverrunStyle.ELLIPSIS);
        name.setMinWidth(0);

        HBox nameRow = new HBox(8, name);
        nameRow.setAlignment(Pos.CENTER_LEFT);
        if (mode == Mode.SUCCESSOR && UserViews.CONVERSATIONS_DATA.isGroupAdmin(conversationId, user.id())) {
            Label roleBadge = new Label("Admin");
            roleBadge.getStyleClass().add("chat-info-role-badge");
            roleBadge.setMinWidth(Region.USE_PREF_SIZE);
            nameRow.getChildren().add(roleBadge);
        }

        String presence = user.presence() == MockUser.Presence.ONLINE ? "Đang hoạt động" : "Ngoại tuyến";
        Label meta = new Label("@" + user.username() + " · " + presence);
        meta.getStyleClass().add("chat-caption");

        VBox text = new VBox(2, nameRow, meta);
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);

        HBox cardContent = new HBox(12, badge, text);
        cardContent.setAlignment(Pos.CENTER_LEFT);
        cardContent.getStyleClass().add("chat-group-candidate-label");
        if (user.presence() == MockUser.Presence.ONLINE) {
            Region onlineDot = new Region();
            onlineDot.getStyleClass().addAll("chat-status-dot", "status-online");
            cardContent.getChildren().add(onlineDot);
        }

        ButtonBase control;
        if (mode == Mode.SUCCESSOR) {
            var radio = new RadioButton();
            radio.setToggleGroup(successorChoices);
            radio.setSelected(selectedUserIds.contains(user.id()));
            radio.setOnAction(event -> {
                selectedUserIds.clear();
                if (radio.isSelected()) {
                    selectedUserIds.add(user.id());
                }
                updateFormState();
            });
            control = radio;
        } else {
            var check = new CheckBox();
            check.setSelected(selectedUserIds.contains(user.id()));
            check.setOnAction(event -> {
                if (check.isSelected()) {
                    selectedUserIds.add(user.id());
                } else {
                    selectedUserIds.remove(user.id());
                }
                updateFormState();
            });
            control = check;
        }
        control.setId("group-candidate-" + user.id());
        cardContent.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(0, control.getWidth() - 56), control.widthProperty()));
        control.setGraphic(cardContent);
        control.getStyleClass().add("chat-group-candidate");
        control.setMaxWidth(Double.MAX_VALUE);
        control.setAccessibleText(user.fullName() + " · " + meta.getText());
        return control;
    }

    private void updateFormState() {
        if (liveService != null) {
            selectionSummary.setText("Chọn thành viên (" + selectedUserIds.size() + " đã chọn)");
            groupNameField.setDisable(liveLoading || liveBusy);
            memberSearchField.setDisable(liveLoading || liveBusy);
            candidates.setDisable(liveBusy);
            if (submitButton != null) submitButton.setDisable(!isValid());
            return;
        }
        if (mode == null) {
            return;
        }
        if (mode == Mode.SUCCESSOR) {
            String chosen = selectedUserIds.stream()
                    .map(usersById::get)
                    .filter(user -> user != null)
                    .map(MockUser::fullName)
                    .findFirst()
                    .orElse(null);
            selectionSummary.setText(chosen == null ? "Chọn một thành viên" : "Đã chọn: " + chosen);
        } else if (mode != Mode.RENAME) {
            selectionSummary.setText("Chọn thành viên (" + selectedUserIds.size() + " đã chọn)");
        }
        if (submitButton != null) {
            submitButton.setDisable(!isValid());
        }
    }

    private boolean isValid() {
        if (mode == null) {
            return false;
        }
        if (liveService != null && (liveLoading || liveBusy || mode == Mode.SUCCESSOR
                || selectedUserIds.size() > 99 || ((mode == Mode.CREATE || mode == Mode.RENAME)
                && groupNameField.getText().strip().length() > 100))) return false;
        return switch (mode) {
            case RENAME -> !groupNameField.getText().isBlank();
            case CREATE -> !groupNameField.getText().isBlank() && !selectedUserIds.isEmpty();
            case ADD, SUCCESSOR -> !selectedUserIds.isEmpty();
        };
    }

    private void enterLive(Input input) {
        liveService = UserApplication.getChatService();
        liveTasks = new UiTaskScope();
        liveActive = true;
        creationId = UUID.randomUUID();
        onSaved = input.onSaved();
        selectedUserIds.clear();
        memberSearchField.clear();
        submitButton = null;
        groupNameField.clear();
        nameSection.setVisible(mode == Mode.CREATE || mode == Mode.RENAME);
        picker.setVisible(mode == Mode.CREATE || mode == Mode.ADD);
        searchSection.setVisible(mode == Mode.CREATE || mode == Mode.ADD);
        description.setText(mode == Mode.RENAME ? "Tên mới sẽ hiển thị với mọi thành viên" : "Chọn bạn bè đủ điều kiện tham gia nhóm");
        description.setVisible(true);
        footnote.setText("Tin nhóm dùng AES-GCM. Người chưa có khóa sẽ chờ thành viên online cấp khóa.");
        footnote.setVisible(true);
        setLiveError("");
        loadLiveData();
    }

    private void loadLiveData() {
        liveLoading = true;
        setLiveError("");
        updateFormState();
        var loading = new Label("Đang tải danh sách thành viên");
        loading.getStyleClass().add("chat-caption");
        loading.setPadding(new Insets(8, 4, 8, 4));
        candidates.getChildren().setAll(loading);
        CompletableFuture<List<GroupDetailDto.Candidate>> request;
        if (mode == Mode.CREATE) request = liveService.groupCandidates(null);
        else request = liveService.groupDetail(UUID.fromString(conversationId)).thenCompose(group -> {
            liveGroup = group;
            return mode == Mode.ADD ? liveService.groupCandidates(group.id()) : CompletableFuture.completedFuture(List.of());
        });
        liveTasks.track(request).whenComplete((users, error) -> Platform.runLater(() -> {
            if (!liveActive) return;
            liveLoading = false;
            if (error != null) {
                setLiveError(LoadFailure.fromThrowable(error).message());
                liveCandidates = List.of();
                Button retry = new Button("Thử tải lại");
                retry.getStyleClass().add("chat-outline");
                retry.setOnAction(event -> loadLiveData());
                candidates.getChildren().setAll(retry);
                updateFormState();
                return;
            }
            if (mode == Mode.RENAME) groupNameField.setText(liveGroup.name());
            liveCandidates = users;
            if (!pendingPreselectedIds.isEmpty()) {
                Set<String> validCandidateIds = users.stream()
                        .map(user -> user.userId().toString())
                        .collect(Collectors.toSet());
                pendingPreselectedIds.stream().filter(validCandidateIds::contains).forEach(selectedUserIds::add);
                pendingPreselectedIds = List.of();
            }
            int visibleRows = Math.clamp(users.size(), 1, 3);
            candidateScroll.setPrefViewportHeight(visibleRows * 56.0 + (visibleRows - 1) * 8.0);
            renderLiveCandidates(memberSearchField.getText());
            updateFormState();
        }));
    }

    private void renderLiveCandidates(String query) {
        String filter = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        candidates.getChildren().clear();
        liveCandidates.stream()
                .filter(user -> user.fullName().toLowerCase(Locale.ROOT).contains(filter)
                        || user.username().toLowerCase(Locale.ROOT).contains(filter))
                .map(this::liveCandidate)
                .forEach(candidates.getChildren()::add);
        if (candidates.getChildren().isEmpty()) {
            var empty = new Label("Không có bạn bè phù hợp để thêm");
            empty.getStyleClass().add("chat-caption");
            empty.setWrapText(true);
            empty.setPadding(new Insets(8, 4, 8, 4));
            candidates.getChildren().add(empty);
        }
    }

    private CheckBox liveCandidate(GroupDetailDto.Candidate user) {
        Label badge = new Label(ConversationAvatar.initials(user.fullName()));
        badge.getStyleClass().add("chat-info-member-avatar");

        Label name = new Label(user.fullName());
        name.getStyleClass().add("chat-result-title");
        name.setTextOverrun(OverrunStyle.ELLIPSIS);
        name.setMinWidth(0);

        Label meta = new Label("@" + user.username());
        meta.getStyleClass().add("chat-caption");
        meta.setTextOverrun(OverrunStyle.ELLIPSIS);

        VBox text = new VBox(2, name, meta);
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);

        HBox cardContent = new HBox(12, badge, text);
        cardContent.setAlignment(Pos.CENTER_LEFT);
        cardContent.getStyleClass().add("chat-group-candidate-label");

        var check = new CheckBox();
        check.setId("group-candidate-" + user.userId());
        check.setSelected(selectedUserIds.contains(user.userId().toString()));
        check.setOnAction(event -> {
            if (check.isSelected()) selectedUserIds.add(user.userId().toString());
            else selectedUserIds.remove(user.userId().toString());
            updateFormState();
        });
        cardContent.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(0, check.getWidth() - 56), check.widthProperty()));
        check.setGraphic(cardContent);
        check.getStyleClass().add("chat-group-candidate");
        check.setMaxWidth(Double.MAX_VALUE);
        check.setAccessibleText(user.fullName() + " · @" + user.username());
        return check;
    }

    private void submitLive(Dialog<ButtonType> dialog, ButtonType result) {
        if (!isValid()) return;
        liveBusy = true;
        setLiveError("");
        updateFormState();
        List<UUID> ids = selectedUserIds.stream().map(UUID::fromString).toList();
        CompletableFuture<GroupDetailDto> request = switch (mode) {
            case CREATE -> liveService.createGroup(creationId, groupNameField.getText(), ids);
            case RENAME -> liveService.renameGroup(UUID.fromString(conversationId), groupNameField.getText());
            case ADD -> liveService.addGroupMembers(UUID.fromString(conversationId), ids);
            case SUCCESSOR -> CompletableFuture.failedFuture(new IllegalStateException("Chức năng chưa sẵn sàng."));
        };
        liveTasks.track(request).whenComplete((group, error) -> Platform.runLater(() -> {
            if (!liveActive) return;
            liveBusy = false;
            updateFormState();
            if (error != null) {
                var failure = LoadFailure.fromThrowable(error);
                setLiveError(failure.cause() instanceof IllegalStateException
                        ? Objects.toString(failure.cause().getMessage(), failure.message()) : failure.message());
                return;
            }
            onSaved.accept(group);
            dialog.setResult(result);
            dialog.close();
        }));
    }

    private void setLiveError(String message) {
        String text = message == null ? "" : message;
        errorLabel.setText(text);
        errorLabel.setVisible(!text.isEmpty());
    }

    @Override
    public void onLeave() {
        liveActive = false;
        pendingPreselectedIds = List.of();
        if (liveTasks != null) liveTasks.close();
    }

    @Override
    public void configureDialog(Dialog<ButtonType> dialog) {
        dialog.setTitle(heading.getText());
        closeButton.setOnAction(event -> dialog.close());
        var pane = dialog.getDialogPane();
        pane.getStyleClass().add("chat-group-dialog");
        for (String name : List.of("chat-tokens.css", "chat.css")) {
            pane.getStylesheets().add(UserViews.class.getResource("/com/chatsystem/user/css/" + name).toExternalForm());
        }

        var cancel = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        String action = switch (mode) {
            case CREATE -> "Tạo nhóm";
            case ADD -> "Thêm thành viên";
            case RENAME -> "Lưu thay đổi";
            case SUCCESSOR -> "Bàn giao Admin";
        };
        var submit = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(cancel, submit);

        var cancelButton = (Button) pane.lookupButton(cancel);
        cancelButton.getStyleClass().add("chat-dialog-cancel");
        ButtonBar.setButtonUniformSize(cancelButton, false);

        submitButton = (Button) pane.lookupButton(submit);
        submitButton.setId("groupFormSubmit");
        submitButton.getStyleClass().add("chat-primary");
        ButtonBar.setButtonUniformSize(submitButton, false);
        submitButton.addEventFilter(ActionEvent.ACTION, event -> {
            if (liveService != null) {
                event.consume();
                submitLive(dialog, submit);
                return;
            }
            if (mode == Mode.SUCCESSOR && isValid()) {
                String successorId = selectedUserIds.iterator().next();
                UserViews.CONVERSATIONS_DATA.transferGroupAdmin(conversationId, successorId);
            }
        });
        updateFormState();
    }
}
