package com.chatsystem.admin.controller.analytics;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.controller.analytics.AnalyticsFiltersController.Counts;
import com.chatsystem.admin.controller.analytics.AnalyticsFiltersController.DateRange;
import com.chatsystem.admin.service.AdminAnalyticsService;
import com.chatsystem.admin.service.MockAdminUserDirectoryService;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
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

public final class ActivityController implements ViewController {
    private static final int PAGE_SIZE = 100;

    @FXML private MonthlyChartController chartController;
    @FXML private AnalyticsFiltersController filtersController;
    @FXML private TableView<AdminActivityRowDto> activityRows;
    @FXML private Label activityCount;
    @FXML private TableColumn<AdminActivityRowDto, String> accountId;
    @FXML private TableColumn<AdminActivityRowDto, String> fullName;
    @FXML private TableColumn<AdminActivityRowDto, String> createdAt;
    @FXML private TableColumn<AdminActivityRowDto, Integer> appOpens;
    @FXML private TableColumn<AdminActivityRowDto, Integer> peopleChattedWith;
    @FXML private TableColumn<AdminActivityRowDto, Integer> groupsChattedIn;

    private final PauseTransition filterDebounce = new PauseTransition(Duration.millis(250));
    private AsyncViewLoader<QueryKey, OffsetPage<AdminActivityRowDto>> tableLoader;
    private AsyncViewLoader<Integer, AdminMonthlySeriesDto> chartLoader;

    @FXML
    private void initialize() {
        AnalyticsTable.bind(accountId, ActivityController::displayAccountId);
        AnalyticsTable.bind(fullName, row -> row.fullName() == null ? "Tài khoản đã xóa vĩnh viễn" : row.fullName());
        AnalyticsTable.bind(createdAt, row -> AnalyticsTable.formatInstant(row.createdAt()));
        AnalyticsTable.bind(appOpens, AdminActivityRowDto::appOpens);
        AnalyticsTable.bind(peopleChattedWith, AdminActivityRowDto::peopleChattedWith);
        AnalyticsTable.bind(groupsChattedIn, AdminActivityRowDto::groupsChattedIn);

        filterDebounce.setOnFinished(event -> reloadActivity());
        tableLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                page -> page == null || page.items().isEmpty(),
                this::onActivityState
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

        filtersController.configure(defaultRange, Counts.ACTIVITY, this::onFiltersChanged);
        chartController.configureLive(
                MonthlyChartController.Measure.ACTIVITY,
                this::loadMonthlyChart,
                filtersController::selectMonth
        );

        if (!analyticsService().isLiveBackend()) {
            loadMonthlyChart(null);
            reloadActivity();
        } else {
            activityCount.setText("0 tài khoản");
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        if (analyticsService().isLiveBackend()) {
            loadMonthlyChart(chartController.selectedYear());
            reloadActivity();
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
            reloadActivity();
            return;
        }
        DateRange range = filtersController.dateRange();
        if (!range.valid()) {
            filterDebounce.stop();
            tableLoader.cancelCurrent();
            activityRows.getItems().clear();
            activityCount.setText("0 tài khoản");
            return;
        }
        filterDebounce.playFromStart();
    }

    private void loadMonthlyChart(Integer year) {
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            chartController.applySeries(service.getMonthlyActiveUsers(year).join());
            return;
        }
        chartLoader.load(year == null ? 0 : year, () -> service.getMonthlyActiveUsers(year));
    }

    private void reloadActivity() {
        filterDebounce.stop();
        DateRange range = filtersController.dateRange();
        chartController.markMonth(filtersController.selectedMonth());
        if (!range.valid()) {
            activityRows.getItems().clear();
            activityCount.setText("0 tài khoản");
            return;
        }

        Integer threshold = filtersController.thresholdValue();
        ActivityMetric metric = threshold == null ? null : filtersController.selectedActivityMetric();
        ComparisonOperator operator = threshold == null ? null : filtersController.comparisonOperator();
        QueryKey key = new QueryKey(
                range.from(),
                range.to(),
                filtersController.nameQuery(),
                metric,
                operator,
                threshold,
                filtersController.sortBy(),
                filtersController.sortDir()
        );
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            OffsetPage<AdminActivityRowDto> page = service.listActivity(
                    key.from(), key.to(), key.name(), key.metric(), key.operator(), key.threshold(),
                    key.sortBy(), key.sortDir(), 0, PAGE_SIZE
            ).join();
            onActivityState(page.items().isEmpty() ? ViewLoadState.empty() : ViewLoadState.content(page));
            return;
        }
        tableLoader.load(key, () -> service.listActivity(
                key.from(), key.to(), key.name(), key.metric(), key.operator(), key.threshold(),
                key.sortBy(), key.sortDir(), 0, PAGE_SIZE));
    }

    private void onActivityState(ViewLoadState<OffsetPage<AdminActivityRowDto>> state) {
        OffsetPage<AdminActivityRowDto> page = state.data();
        if (page != null) {
            activityRows.getItems().setAll(page.items());
            activityCount.setText(page.totalItems() + " tài khoản");
            return;
        }
        if (state.status() == ViewLoadStatus.EMPTY) {
            activityRows.getItems().clear();
            activityCount.setText("0 tài khoản");
        } else if (state.status() == ViewLoadStatus.RETRYABLE_ERROR || state.status() == ViewLoadStatus.DISCONNECTED) {
            activityRows.getItems().clear();
            String message = state.failure() == null ? "Không tải được dữ liệu." : state.failure().message();
            activityCount.setText(message);
        }
    }

    private void onChartState(ViewLoadState<AdminMonthlySeriesDto> state) {
        if (state.data() != null) {
            chartController.applySeries(state.data());
        }
    }

    private static String displayAccountId(AdminActivityRowDto row) {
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

    private record QueryKey(
            LocalDate from,
            LocalDate to,
            String name,
            ActivityMetric metric,
            ComparisonOperator operator,
            Integer threshold,
            String sortBy,
            SortDirection sortDir
    ) {
    }
}
