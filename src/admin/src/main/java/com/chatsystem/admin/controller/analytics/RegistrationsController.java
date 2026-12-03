package com.chatsystem.admin.controller.analytics;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.controller.analytics.AnalyticsFiltersController.Counts;
import com.chatsystem.admin.controller.analytics.AnalyticsFiltersController.DateRange;
import com.chatsystem.admin.service.AdminAnalyticsService;
import com.chatsystem.admin.service.MockAdminUserDirectoryService;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.async.ViewLoadStatus;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import java.time.LocalDate;
import java.util.UUID;
import javafx.animation.PauseTransition;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.util.Duration;

public final class RegistrationsController implements ViewController {
    private static final int PAGE_SIZE = 100;

    @FXML private MonthlyChartController chartController;
    @FXML private AnalyticsFiltersController filtersController;
    @FXML private TableView<AdminRegistrationRowDto> registrationRows;
    @FXML private Label registrationCount;
    @FXML private TableColumn<AdminRegistrationRowDto, String> accountId;
    @FXML private TableColumn<AdminRegistrationRowDto, String> fullName;
    @FXML private TableColumn<AdminRegistrationRowDto, String> email;
    @FXML private TableColumn<AdminRegistrationRowDto, String> status;
    @FXML private TableColumn<AdminRegistrationRowDto, String> createdAt;

    private final PauseTransition filterDebounce = new PauseTransition(Duration.millis(250));
    private AsyncViewLoader<QueryKey, OffsetPage<AdminRegistrationRowDto>> tableLoader;
    private AsyncViewLoader<Integer, AdminMonthlySeriesDto> chartLoader;

    @FXML
    private void initialize() {
        AnalyticsTable.bind(accountId, RegistrationsController::displayAccountId);
        AnalyticsTable.bind(fullName, row -> row.fullName() == null ? "Tài khoản đã xóa vĩnh viễn" : row.fullName());
        AnalyticsTable.bind(email, row -> row.email() == null ? "—" : row.email());
        AnalyticsTable.bind(status, row -> {
            if (row.status() == null) {
                return "Đã xóa vĩnh viễn";
            }
            return switch (row.status()) {
                case ACTIVE -> "Hoạt động";
                case LOCKED -> "Bị khóa";
                case DELETED -> "Xóa mềm";
            };
        });
        AnalyticsTable.bind(createdAt, row -> AnalyticsTable.formatInstant(row.registeredAt()));

        filterDebounce.setOnFinished(event -> reloadRegistrations());
        tableLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                page -> page == null || page.items().isEmpty(),
                this::onRegistrationsState
        );
        chartLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                series -> series == null,
                this::onChartState
        );

        DateRange defaultRange;
        if (analyticsService().isLiveBackend()) {
            LocalDate today = LocalDate.now(MockData.DISPLAY_ZONE);
            defaultRange = new DateRange(today.minusDays(29), today);
        } else {
            MockData data = MockData.create();
            defaultRange = new DateRange(data.activityFrom(), data.snapshotDate());
        }

        filtersController.configure(defaultRange, Counts.NONE, this::onFiltersChanged);
        chartController.configureLive(
                MonthlyChartController.Measure.REGISTRATIONS,
                this::loadMonthlyChart,
                filtersController::selectMonth
        );

        if (!analyticsService().isLiveBackend()) {
            loadMonthlyChart(null);
            reloadRegistrations();
        } else {
            registrationCount.setText("0 tài khoản");
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        if (analyticsService().isLiveBackend()) {
            loadMonthlyChart(chartController.selectedYear());
            reloadRegistrations();
        }
    }

    @Override
    public void onLeave() {
        filterDebounce.stop();
        if (tableLoader != null) {
            tableLoader.cancelCurrent();
        }
        if (chartLoader != null) {
            chartLoader.cancelCurrent();
        }
    }

    private void onFiltersChanged() {
        chartController.markMonth(filtersController.selectedMonth());
        if (!analyticsService().isLiveBackend()) {
            reloadRegistrations();
            return;
        }
        DateRange range = filtersController.dateRange();
        if (!range.valid()) {
            filterDebounce.stop();
            tableLoader.cancelCurrent();
            registrationRows.getItems().clear();
            registrationCount.setText("0 tài khoản");
            return;
        }
        filterDebounce.playFromStart();
    }

    private void loadMonthlyChart(Integer year) {
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            chartController.applySeries(service.getMonthlyRegistrations(year).join());
            return;
        }
        chartLoader.load(year == null ? 0 : year, () -> service.getMonthlyRegistrations(year));
    }

    private void reloadRegistrations() {
        filterDebounce.stop();
        DateRange range = filtersController.dateRange();
        chartController.markMonth(filtersController.selectedMonth());
        if (!range.valid()) {
            registrationRows.getItems().clear();
            registrationCount.setText("0 tài khoản");
            return;
        }

        QueryKey key = new QueryKey(
                range.from(),
                range.to(),
                filtersController.nameQuery(),
                filtersController.sortBy(),
                filtersController.sortDir()
        );
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            OffsetPage<AdminRegistrationRowDto> page = service.listRegistrations(
                    key.from(), key.to(), key.name(), key.sortBy(), key.sortDir(), 0, PAGE_SIZE
            ).join();
            onRegistrationsState(page.items().isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(page));
            return;
        }
        tableLoader.load(key, () -> service.listRegistrations(
                key.from(), key.to(), key.name(), key.sortBy(), key.sortDir(), 0, PAGE_SIZE));
    }

    private void onRegistrationsState(ViewLoadState<OffsetPage<AdminRegistrationRowDto>> state) {
        OffsetPage<AdminRegistrationRowDto> page = state.data();
        if (page != null) {
            registrationRows.getItems().setAll(page.items());
            registrationCount.setText(page.totalItems() + " tài khoản");
            return;
        }
        if (state.status() == ViewLoadStatus.EMPTY) {
            registrationRows.getItems().clear();
            registrationCount.setText("0 tài khoản");
        } else if (state.status() == ViewLoadStatus.RETRYABLE_ERROR || state.status() == ViewLoadStatus.DISCONNECTED) {
            registrationRows.getItems().clear();
            String message = state.failure() == null ? "Không tải được dữ liệu." : state.failure().message();
            registrationCount.setText(message);
        }
    }

    private void onChartState(ViewLoadState<AdminMonthlySeriesDto> state) {
        if (state.data() != null) {
            chartController.applySeries(state.data());
        }
    }

    private static String displayAccountId(AdminRegistrationRowDto row) {
        UUID id = row.userId() != null ? row.userId() : row.accountKey();
        if (!analyticsService().isLiveBackend()
                && AdminApplication.getServices().adminUserDirectoryService() instanceof MockAdminUserDirectoryService mock) {
            return mock.findMockUser(id).map(MockUser::id).orElse(shortId(id));
        }
        return shortId(id);
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private static AdminAnalyticsService analyticsService() {
        return AdminApplication.getServices().adminAnalyticsService();
    }

    private record QueryKey(LocalDate from, LocalDate to, String name, String sortBy, SortDirection sortDir) {
    }
}
