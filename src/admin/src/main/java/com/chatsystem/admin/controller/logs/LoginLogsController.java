package com.chatsystem.admin.controller.logs;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.service.AdminLoginLogService;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.SubmitActionGuard;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.async.ViewLoadStatus;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.StateContentPane;
import com.chatsystem.desktop.skeleton.TableSkeleton;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.StackPane;

public final class LoginLogsController implements ViewController {
    private static final int PAGE_LIMIT = 50;
    private static final PseudoClass DAY_START = PseudoClass.getPseudoClass("day-start");
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(MockData.DISPLAY_ZONE);

    @FXML private Label loginCount;
    @FXML private StackPane loginEventsHost;
    @FXML private TableView<AdminLoginHistoryItemDto> loginEvents;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loggedInAt;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> username;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> fullName;
    @FXML private Button loadMoreButton;

    private final SimpleBooleanProperty reducedMotion = new SimpleBooleanProperty(false);
    private StateContentPane tableStatePane;
    private AsyncViewLoader<String, CursorPage<AdminLoginHistoryItemDto>> logsLoader;
    private SubmitActionGuard loadMoreGuard;
    private String nextCursor;

    @FXML
    private void initialize() {
        loggedInAt.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(DATE_TIME.format(row.getValue().loggedInAt())));
        username.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(row.getValue().username() == null ? "—" : row.getValue().username()));
        fullName.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(row.getValue().fullName() == null
                        ? "Tài khoản đã xóa vĩnh viễn"
                        : row.getValue().fullName()));

        loginEvents.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        loginEvents.setRowFactory(table -> new TableRow<>() {
            @Override
            protected void updateItem(AdminLoginHistoryItemDto log, boolean empty) {
                super.updateItem(log, empty);
                int index = getIndex();
                boolean startsDay = !empty && (index == 0
                        || !displayDate(log).equals(displayDate(table.getItems().get(index - 1))));
                pseudoClassStateChanged(DAY_START, startsDay);
            }
        });

        tableStatePane = new StateContentPane(loginEvents, new TableSkeleton(), reducedMotion);
        tableStatePane.setEmptyState("Chưa có lượt đăng nhập", "Nhật ký hệ thống hiện chưa ghi nhận sự kiện nào.");
        tableStatePane.setOnRetry(this::reloadFirstPage);
        loginEventsHost.getChildren().setAll(tableStatePane);

        logsLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                page -> page == null || page.items().isEmpty(),
                this::onLogsState
        );
        loadMoreGuard = new SubmitActionGuard(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                busy -> loadMoreButton.setDisable(busy)
        );

        if (!logService().isLiveBackend()) {
            reloadFirstPage();
        } else {
            loginCount.setText("0 lượt đăng nhập");
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        reducedMotion.bind(navigator.themes().reducedMotionProperty());
        if (logService().isLiveBackend()) {
            reloadFirstPage();
        }
    }

    @Override
    public void onLeave() {
        if (logsLoader != null) {
            logsLoader.cancelCurrent();
        }
        if (loadMoreGuard != null) {
            loadMoreGuard.cancel();
        }
    }

    @FXML
    private void loadMore() {
        String cursor = nextCursor;
        if (cursor == null || !logService().isLiveBackend()) {
            return;
        }
        loadMoreGuard.submit(
                () -> logService().listGlobalLogs(PAGE_LIMIT, cursor),
                page -> {
                    loadMoreButton.setText("Tải thêm");
                    loginEvents.getItems().addAll(page.items());
                    updateFooter(page.nextCursor(), page.hasMore());
                },
                failure -> loadMoreButton.setText("Thử tải thêm lại")
        );
    }

    private void reloadFirstPage() {
        AdminLoginLogService service = logService();
        if (!service.isLiveBackend()) {
            CursorPage<AdminLoginHistoryItemDto> page = service.listGlobalLogs(PAGE_LIMIT, null).join();
            onLogsState(page.items().isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(page));
            return;
        }
        loadMoreGuard.cancel();
        logsLoader.load("global", () -> service.listGlobalLogs(PAGE_LIMIT, null));
    }

    private void onLogsState(ViewLoadState<CursorPage<AdminLoginHistoryItemDto>> state) {
        tableStatePane.apply(state);
        CursorPage<AdminLoginHistoryItemDto> page = state.data();
        if (page == null) {
            if (state.status() != ViewLoadStatus.LOADING) {
                loginEvents.getItems().clear();
                loginCount.setText("0 lượt đăng nhập");
                updateFooter(null, false);
            }
            return;
        }
        loginEvents.getItems().setAll(page.items());
        updateFooter(page.nextCursor(), page.hasMore());
    }

    private void updateFooter(String cursor, boolean hasMore) {
        nextCursor = hasMore ? cursor : null;
        loginCount.setText(loginEvents.getItems().size() + " lượt đăng nhập");
        loadMoreButton.setVisible(hasMore);
        loadMoreButton.setManaged(hasMore);
    }

    private static AdminLoginLogService logService() {
        return AdminApplication.getServices().adminLoginLogService();
    }

    private static LocalDate displayDate(AdminLoginHistoryItemDto log) {
        return log.loggedInAt().atZone(MockData.DISPLAY_ZONE).toLocalDate();
    }
}
