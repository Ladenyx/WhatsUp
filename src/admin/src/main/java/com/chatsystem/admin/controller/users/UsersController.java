package com.chatsystem.admin.controller.users;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.AdminViews;
import com.chatsystem.admin.navigation.AdminViewInputs;
import com.chatsystem.admin.navigation.AdminViewInputs.Action;
import com.chatsystem.admin.service.AdminUserDirectoryService;
import com.chatsystem.admin.service.AdminUserFilter;
import com.chatsystem.admin.service.AdminUserManagementService;
import com.chatsystem.admin.service.MockAdminUserDirectoryService;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.AdminUserListItemDto;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.async.ViewLoadStatus;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.StateContentPane;
import com.chatsystem.desktop.skeleton.TableSkeleton;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

public final class UsersController implements ViewController {
    private static final int PAGE_SIZE = 25;
    private static final int LOGIN_HISTORY_LIMIT = 50;
    private static final int FRIENDS_PAGE_SIZE = 100;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withZone(MockData.DISPLAY_ZONE);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm")
            .withZone(MockData.DISPLAY_ZONE);
    private static final PseudoClass MISSING = PseudoClass.getPseudoClass("missing");
    private static final PseudoClass DESTRUCTIVE = PseudoClass.getPseudoClass("destructive");

    @FXML private TextField nameFilter;
    @FXML private TextField usernameFilter;
    @FXML private ToggleGroup statusFilters;
    @FXML private ToggleButton allUsers;
    @FXML private ToggleButton activeUsers;
    @FXML private ToggleButton lockedUsers;
    @FXML private ToggleButton deletedUsers;
    @FXML private Hyperlink clearFilters;
    @FXML private Label userCount;
    @FXML private HBox paginationBar;
    @FXML private Button prevPage;
    @FXML private Label pageIndicator;
    @FXML private Button nextPage;
    @FXML private StackPane userTableHost;
    @FXML private TableView<AdminUserListItemDto> userTable;
    @FXML private TableColumn<AdminUserListItemDto, AdminUserListItemDto> userIdentity;
    @FXML private TableColumn<AdminUserListItemDto, AccountStatus> userStatus;
    @FXML private TableColumn<AdminUserListItemDto, Instant> userCreated;
    @FXML private VBox unselectedProfile;
    @FXML private ScrollPane userInspector;
    @FXML private Label profileInitials;
    @FXML private Label profileName;
    @FXML private Label profileHandle;
    @FXML private Label profileIdentity;
    @FXML private Label profileStatus;
    @FXML private Label deletionNotice;
    @FXML private Label profileEmail;
    @FXML private Label profileAddress;
    @FXML private Label profileBirthDate;
    @FXML private Label profileGender;
    @FXML private Button editUser;
    @FXML private Button toggleLock;
    @FXML private FontIcon lockIcon;
    @FXML private Button resetPassword;
    @FXML private Button deleteOrRestore;
    @FXML private FontIcon lifecycleIcon;
    @FXML private TableView<AdminLoginHistoryItemDto> loginHistory;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loginAt;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loginApp;
    @FXML private TableView<AdminUserFriendDto> friends;
    @FXML private TableColumn<AdminUserFriendDto, String> friendName;
    @FXML private TableColumn<AdminUserFriendDto, String> friendUsername;
    @FXML private Label friendCount;

    private final SimpleBooleanProperty reducedMotion = new SimpleBooleanProperty(false);
    private final PauseTransition filterDebounce = new PauseTransition(Duration.millis(250));
    private StateContentPane tableStatePane;
    private AsyncViewLoader<AdminUserFilter, OffsetPage<AdminUserListItemDto>> directoryLoader;
    private AsyncViewLoader<UUID, UserInspectorSnapshot> inspectorLoader;
    private ViewNavigator navigator;
    private AdminUserDetailDto selectedDetail;
    private boolean suppressReload;
    private boolean suppressSelectionChange;
    private boolean pendingInspectorRefresh;
    private int currentPage;
    private int totalPages;

    @FXML
    private void initialize() {
        configureTables();
        tableStatePane = new StateContentPane(userTable, new TableSkeleton(), reducedMotion);
        tableStatePane.setEmptyState("Không tìm thấy tài khoản", "Thử thay đổi từ khóa hoặc bộ lọc trạng thái.");
        tableStatePane.setOnRetry(this::reloadDirectory);
        userTableHost.getChildren().setAll(tableStatePane);

        activeUsers.setUserData(AccountStatus.ACTIVE);
        lockedUsers.setUserData(AccountStatus.LOCKED);
        deletedUsers.setUserData(AccountStatus.DELETED);

        filterDebounce.setOnFinished(event -> reloadDirectory());
        nameFilter.textProperty().addListener((observable, previous, current) -> scheduleFilterReload());
        usernameFilter.textProperty().addListener((observable, previous, current) -> scheduleFilterReload());
        statusFilters.selectedToggleProperty().addListener((observable, previous, current) -> {
            if (current == null) {
                statusFilters.selectToggle(previous);
            } else if (!suppressReload) {
                currentPage = 0;
                reloadDirectory();
            }
        });
        clearFilters.visibleProperty().bind(clearFilters.disableProperty().not());
        clearFilters.managedProperty().bind(clearFilters.visibleProperty());
        userTable.getSelectionModel().selectedItemProperty().addListener((observable, previous, selected) -> {
            if (!suppressSelectionChange) {
                showProfile(selected);
            }
        });

        directoryLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                page -> page == null || page.items().isEmpty(),
                this::onDirectoryState
        );
        inspectorLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                snapshot -> snapshot == null,
                this::onInspectorState
        );
        if (!directoryService().isLiveBackend()) {
            reloadDirectory();
        } else {
            clearFilters.setDisable(true);
            userCount.setText("0 tài khoản");
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        this.navigator = navigator;
        reducedMotion.bind(navigator.themes().reducedMotionProperty());
        if (directoryService().isLiveBackend()) {
            reloadDirectory();
        }
    }

    @Override
    public void onLeave() {
        filterDebounce.stop();
        if (directoryLoader != null) {
            directoryLoader.cancelCurrent();
        }
        if (inspectorLoader != null) {
            inspectorLoader.cancelCurrent();
        }
    }

    private void configureTables() {
        userIdentity.setCellValueFactory(row -> new ReadOnlyObjectWrapper<>(row.getValue()));
        userIdentity.setCellFactory(column -> new IdentityCell());
        userStatus.setCellValueFactory(row -> new ReadOnlyObjectWrapper<>(row.getValue().status()));
        userStatus.setCellFactory(column -> new TableCell<>() {
            private final Label badge = new Label();

            @Override
            protected void updateItem(AccountStatus status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) {
                    setGraphic(null);
                    return;
                }
                showStatus(badge, status);
                setGraphic(badge);
            }
        });
        userCreated.setCellValueFactory(row -> new ReadOnlyObjectWrapper<>(row.getValue().createdAt()));
        userCreated.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(Instant createdAt, boolean empty) {
                super.updateItem(createdAt, empty);
                setText(empty || createdAt == null ? null : DATE.format(createdAt));
            }
        });
        suppressReload = true;
        userTable.setSortPolicy(table -> {
            if (!suppressReload) {
                currentPage = 0;
                reloadDirectory();
            }
            return true;
        });
        userTable.getSortOrder().add(userIdentity);
        suppressReload = false;
        userTable.getFocusModel().focus(-1);

        bindText(loginAt, login -> DATE_TIME.format(login.loggedInAt()));
        bindText(loginApp, login -> login.scope() == SessionScope.USER_CLIENT ? "User Client" : "Admin App");
        bindText(friendName, AdminUserFriendDto::fullName);
        bindText(friendUsername, friend -> "@" + friend.username());
    }

    private void scheduleFilterReload() {
        if (suppressReload) {
            return;
        }
        currentPage = 0;
        if (!directoryService().isLiveBackend()) {
            reloadDirectory();
            return;
        }
        filterDebounce.playFromStart();
    }

    private void reloadDirectory() {
        filterDebounce.stop();
        AdminUserFilter filter = buildFilter();
        clearFilters.setDisable(filter.name() == null && filter.username() == null && filter.status() == null);

        AdminUserDirectoryService service = directoryService();
        if (!service.isLiveBackend()) {
            OffsetPage<AdminUserListItemDto> page = service.listUsers(filter).join();
            onDirectoryState(page.items().isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(page));
            return;
        }
        directoryLoader.load(filter, () -> service.listUsers(filter));
    }

    private void refreshAfterMutation() {
        pendingInspectorRefresh = true;
        reloadDirectory();
    }

    private void onDirectoryState(ViewLoadState<OffsetPage<AdminUserListItemDto>> state) {
        tableStatePane.apply(state);
        OffsetPage<AdminUserListItemDto> page = state.data();
        if (page == null) {
            if (state.status() != ViewLoadStatus.LOADING) {
                pendingInspectorRefresh = false;
                userTable.getItems().clear();
                userTable.getSelectionModel().clearSelection();
                userCount.setText("0 tài khoản");
                totalPages = 0;
                setShown(paginationBar, false);
            }
            return;
        }
        AdminUserListItemDto previousSelection = userTable.getSelectionModel().getSelectedItem();
        UUID selectedId = previousSelection == null ? null : previousSelection.id();
        boolean forceInspectorRefresh = pendingInspectorRefresh;
        pendingInspectorRefresh = false;

        AdminUserListItemDto matchedItem = selectedId == null
                ? null
                : page.items().stream().filter(item -> item.id().equals(selectedId)).findFirst().orElse(null);

        suppressSelectionChange = true;
        try {
            userTable.getItems().setAll(page.items());
            if (matchedItem != null) {
                userTable.getSelectionModel().select(matchedItem);
            } else {
                userTable.getSelectionModel().clearSelection();
            }
        } finally {
            suppressSelectionChange = false;
        }

        userCount.setText(page.totalItems() + " tài khoản");
        totalPages = page.totalPages();
        boolean showPagination = totalPages > 1;
        setShown(paginationBar, showPagination);
        if (showPagination) {
            pageIndicator.setText("Trang " + (page.page() + 1) + "/" + totalPages);
            prevPage.setDisable(page.page() <= 0);
            nextPage.setDisable(page.page() + 1 >= totalPages);
        }
        if (selectedId != null) {
            if (matchedItem == null) {
                showProfile(null);
            } else if (forceInspectorRefresh || !matchedItem.equals(previousSelection)) {
                showProfile(matchedItem);
            }
        }
    }

    private AdminUserFilter buildFilter() {
        var selectedFilter = statusFilters.getSelectedToggle();
        AccountStatus status = selectedFilter == null ? null : (AccountStatus) selectedFilter.getUserData();
        String sortBy = "fullName";
        SortDirection sortDir = SortDirection.ASC;
        if (!userTable.getSortOrder().isEmpty()) {
            TableColumn<AdminUserListItemDto, ?> sortColumn = userTable.getSortOrder().getFirst();
            if (sortColumn == userCreated) {
                sortBy = "createdAt";
            }
            if (sortColumn.getSortType() == TableColumn.SortType.DESCENDING) {
                sortDir = SortDirection.DESC;
            }
        }
        return new AdminUserFilter(
                nameFilter.getText(),
                usernameFilter.getText(),
                status,
                sortBy,
                sortDir,
                currentPage,
                PAGE_SIZE
        );
    }

    @FXML
    private void clearFilters() {
        suppressReload = true;
        try {
            nameFilter.clear();
            usernameFilter.clear();
            statusFilters.selectToggle(allUsers);
        } finally {
            suppressReload = false;
        }
        currentPage = 0;
        reloadDirectory();
        nameFilter.requestFocus();
    }

    @FXML
    private void previousPage() {
        if (currentPage > 0) {
            currentPage--;
            reloadDirectory();
        }
    }

    @FXML
    private void nextPage() {
        if (currentPage + 1 < totalPages) {
            currentPage++;
            reloadDirectory();
        }
    }

    private void showProfile(AdminUserListItemDto item) {
        if (item == null) {
            selectedDetail = null;
            inspectorLoader.cancelCurrent();
            setShown(unselectedProfile, true);
            setShown(userInspector, false);
            return;
        }
        setShown(unselectedProfile, false);
        setShown(userInspector, true);

        AdminUserManagementService service = managementService();
        if (!service.isLiveBackend()) {
            UserInspectorSnapshot snapshot = loadSnapshot(item.id()).join();
            renderFullInspector(snapshot, displayIdentityText(item.id()));
            return;
        }

        renderLoadingSummaryProfile(item);
        loadLiveInspector(item.id());
    }

    private void loadLiveInspector(UUID userId) {
        inspectorLoader.load(userId, () -> loadSnapshot(userId));
    }

    private CompletableFuture<UserInspectorSnapshot> loadSnapshot(UUID userId) {
        AdminUserManagementService service = managementService();
        CompletableFuture<AdminUserDetailDto> detailFuture = service.getUserDetail(userId);
        CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> historyFuture =
                service.getUserLoginHistory(userId, LOGIN_HISTORY_LIMIT, null);
        CompletableFuture<OffsetPage<AdminUserFriendDto>> friendsFuture =
                service.getUserFriends(userId, 0, FRIENDS_PAGE_SIZE);
        return CompletableFuture.allOf(detailFuture, historyFuture, friendsFuture)
                .thenApply(ignored -> new UserInspectorSnapshot(
                        detailFuture.join(),
                        historyFuture.join().items(),
                        friendsFuture.join()
                ));
    }

    private void onInspectorState(ViewLoadState<UserInspectorSnapshot> state) {
        AdminUserListItemDto selected = userTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        if (state.status() == ViewLoadStatus.CONTENT && state.data() != null) {
            UserInspectorSnapshot snapshot = state.data();
            if (!snapshot.detail().id().equals(selected.id())) {
                return;
            }
            renderFullInspector(snapshot, "ID " + snapshot.detail().id());
        } else if (state.status() == ViewLoadStatus.RETRYABLE_ERROR
                || state.status() == ViewLoadStatus.DISCONNECTED) {
            String message = state.failure() == null
                    ? "Không tải được chi tiết hồ sơ."
                    : state.failure().message();
            showProfileValue(profileEmail, message);
            configureActionButtons(selected.status(), selected.role() == UserRole.ADMIN, true);
        }
    }

    private void renderLoadingSummaryProfile(AdminUserListItemDto item) {
        selectedDetail = null;
        renderHeader(item.fullName(), item.username(), "ID " + item.id(), item.status());
        showProfileValue(profileEmail, "");
        showProfileValue(profileAddress, "");
        showProfileValue(profileBirthDate, "");
        showProfileValue(profileGender, "");

        boolean deleted = item.status() == AccountStatus.DELETED;
        setShown(deletionNotice, deleted);
        deletionNotice.setText(deleted ? "Đang tải thông tin xóa mềm..." : "");
        configureActionButtons(item.status(), item.role() == UserRole.ADMIN, true);

        setDetailRows(loginHistory, List.of());
        setDetailRows(friends, List.of());
        friendCount.setText("Đang tải bạn bè...");
        userInspector.setVvalue(0);
    }

    private void renderFullInspector(UserInspectorSnapshot snapshot, String identityText) {
        AdminUserDetailDto detail = snapshot.detail();
        selectedDetail = detail;
        renderHeader(detail.fullName(), detail.username(), identityText, detail.status());
        showProfileValue(profileEmail, detail.email());
        showProfileValue(profileAddress, detail.address());
        showProfileValue(profileBirthDate, detail.dateOfBirth() == null ? "" : DATE.format(detail.dateOfBirth()));
        showProfileValue(profileGender, genderLabel(detail.gender()));

        boolean deleted = detail.status() == AccountStatus.DELETED;
        setShown(deletionNotice, deleted);
        deletionNotice.setText(deleted
                ? "Đã xóa " + DATE_TIME.format(detail.deletedAt())
                        + "\nKhôi phục trước " + DATE_TIME.format(detail.restoreDeadlineAt())
                : "");
        configureActionButtons(detail.status(), detail.role() == UserRole.ADMIN, false);

        setDetailRows(loginHistory, snapshot.loginHistory());
        setDetailRows(friends, snapshot.friends().items());
        friendCount.setText(snapshot.friends().totalItems() + " bạn bè trực tiếp");
        userInspector.setVvalue(0);
    }

    private String displayIdentityText(UUID userId) {
        if (directoryService() instanceof MockAdminUserDirectoryService mockService) {
            return "ID " + mockService.findMockUser(userId).map(MockUser::id).orElse(userId.toString());
        }
        return "ID " + userId;
    }

    private void renderHeader(String fullName, String username, String identityText, AccountStatus status) {
        profileInitials.setText(initialsOf(fullName));
        profileName.setText(fullName);
        profileHandle.setText("@" + username);
        profileIdentity.setText(identityText);
        showStatus(profileStatus, status);
    }

    private void configureActionButtons(AccountStatus status, boolean isAdminAccount, boolean summaryOnly) {
        boolean deleted = status == AccountStatus.DELETED;
        boolean locked = status == AccountStatus.LOCKED;
        editUser.setDisable(summaryOnly || deleted);
        toggleLock.setDisable(summaryOnly || deleted || isAdminAccount);
        resetPassword.setDisable(summaryOnly || deleted || isAdminAccount);
        deleteOrRestore.setDisable(summaryOnly || isAdminAccount);
        toggleLock.setText(locked ? "Mở khóa tài khoản" : "Khóa tài khoản");
        lockIcon.setIconCode(locked ? Feather.UNLOCK : Feather.LOCK);
        deleteOrRestore.setText(deleted ? "Khôi phục trước hạn" : "Xóa mềm 30 ngày");
        lifecycleIcon.setIconCode(deleted ? Feather.ROTATE_CCW : Feather.TRASH_2);
        deleteOrRestore.pseudoClassStateChanged(DESTRUCTIVE, !deleted);
    }

    @FXML
    private void openCreateUser() {
        navigator.showModal(AdminViews.EDIT_USER, new AdminViewInputs.CreateUser(this::refreshAfterMutation));
    }

    @FXML
    private void openEditUser() {
        var item = userTable.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        navigator.showModal(
                AdminViews.EDIT_USER,
                new AdminViewInputs.EditUser(selectedTargetId(item), currentDetailFor(item), this::refreshAfterMutation)
        );
    }

    @FXML
    private void openLockConfirmation() {
        var item = userTable.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        openConfirmation(item, item.status() == AccountStatus.LOCKED ? Action.UNLOCK_USER : Action.LOCK_USER);
    }

    @FXML
    private void openResetConfirmation() {
        var item = userTable.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        openConfirmation(item, Action.RESET_PASSWORD);
    }

    @FXML
    private void openDeletionConfirmation() {
        var item = userTable.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        openConfirmation(item, item.status() == AccountStatus.DELETED ? Action.RESTORE_USER : Action.SOFT_DELETE_USER);
    }

    private void openConfirmation(AdminUserListItemDto item, Action action) {
        navigator.showModal(
                AdminViews.CONFIRM_ACTION,
                new AdminViewInputs.ConfirmAction(
                        action,
                        selectedTargetId(item),
                        currentDetailFor(item),
                        this::refreshAfterMutation
                )
        );
    }

    private AdminUserDetailDto currentDetailFor(AdminUserListItemDto item) {
        if (!managementService().isLiveBackend()) {
            return null;
        }
        if (selectedDetail != null && selectedDetail.id().equals(item.id())) {
            return selectedDetail;
        }
        return null;
    }

    private String selectedTargetId(AdminUserListItemDto item) {
        if (directoryService() instanceof MockAdminUserDirectoryService mockService) {
            return mockService.findMockUser(item.id()).map(MockUser::id).orElse(item.id().toString());
        }
        return item.id().toString();
    }

    @FXML
    private void openLoginLogs() {
        navigator.navigate(AdminViews.LOGIN_LOGS);
    }

    private static AdminUserDirectoryService directoryService() {
        return AdminApplication.getServices().adminUserDirectoryService();
    }

    private static AdminUserManagementService managementService() {
        return AdminApplication.getServices().adminUserManagementService();
    }

    private static String genderLabel(Gender gender) {
        if (gender == null) {
            return "";
        }
        return switch (gender) {
            case MALE -> "Nam";
            case FEMALE -> "Nữ";
            case OTHER -> "Khác";
        };
    }

    private static String initialsOf(String fullName) {
        String trimmed = fullName == null ? "" : fullName.strip();
        if (trimmed.isEmpty()) {
            return "?";
        }
        var names = trimmed.split("\\s+");
        String first = names[0].substring(0, 1);
        String last = names.length > 1 ? names[names.length - 1].substring(0, 1) : "";
        return (first + last).toUpperCase(Locale.ROOT);
    }

    private static <T> void bindText(TableColumn<T, String> column, Function<T, String> text) {
        column.setCellValueFactory(row -> new ReadOnlyObjectWrapper<>(text.apply(row.getValue())));
    }

    private static <T> void setDetailRows(TableView<T> table, List<T> rows) {
        table.getItems().setAll(rows);
        table.setPrefHeight(36 + table.getFixedCellSize() * Math.clamp(rows.size(), 2, 5));
        table.setMaxHeight(table.getPrefHeight());
        table.getSelectionModel().clearSelection();
        table.getFocusModel().focus(-1);
        table.scrollTo(0);
    }

    private static void showProfileValue(Label label, String value) {
        boolean missing = value == null || value.isBlank();
        label.setText(missing ? "Chưa cung cấp" : value);
        label.pseudoClassStateChanged(MISSING, missing);
    }

    private static void showStatus(Label label, AccountStatus status) {
        String text = switch (status) {
            case ACTIVE -> "Hoạt động";
            case LOCKED -> "Bị khóa";
            case DELETED -> "Xóa mềm";
        };
        if (label.getGraphic() == null) {
            var dot = new Region();
            dot.getStyleClass().add("admin-status-dot");
            label.setGraphic(dot);
        }
        label.setText(text);
        label.getStyleClass().setAll("label", "admin-user-status", "status-" + status.name().toLowerCase(Locale.ROOT));
    }

    private static void setShown(Node node, boolean shown) {
        node.setManaged(shown);
        node.setVisible(shown);
    }

    private record UserInspectorSnapshot(
            AdminUserDetailDto detail,
            List<AdminLoginHistoryItemDto> loginHistory,
            OffsetPage<AdminUserFriendDto> friends
    ) {
    }

    private static final class IdentityCell extends TableCell<AdminUserListItemDto, AdminUserListItemDto> {
        private final Label name = new Label();
        private final Label username = new Label();
        private final VBox identity = new VBox(2, name, username);
        private final Tooltip tooltip = new Tooltip();

        private IdentityCell() {
            name.getStyleClass().add("admin-user-name");
            username.getStyleClass().add("caption");
            identity.setMinWidth(0);
        }

        @Override
        protected void updateItem(AdminUserListItemDto user, boolean empty) {
            super.updateItem(user, empty);
            if (empty || user == null) {
                setGraphic(null);
                setTooltip(null);
                setAccessibleText(null);
                return;
            }
            String details = user.fullName() + " · @" + user.username();
            name.setText(user.fullName());
            username.setText("@" + user.username());
            tooltip.setText(details);
            setAccessibleText(details);
            setTooltip(tooltip);
            setGraphic(identity);
        }
    }
}
