package com.chatsystem.admin.controller.analytics;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.controller.analytics.AnalyticsFiltersController.Counts;
import com.chatsystem.admin.service.AdminAnalyticsService;
import com.chatsystem.admin.service.MockAdminUserDirectoryService;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkRowDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.async.ViewLoadStatus;
import com.chatsystem.desktop.mock.model.MockUser;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import java.util.UUID;
import javafx.animation.PauseTransition;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.util.Duration;

public final class FriendNetworkController implements ViewController {
    private static final int PAGE_SIZE = 100;

    @FXML private MonthlyChartController chartController;
    @FXML private AnalyticsFiltersController filtersController;
    @FXML private Label currentAccounts;
    @FXML private Label connectedAccounts;
    @FXML private TableView<AdminFriendNetworkRowDto> networkRows;
    @FXML private Label networkCount;
    @FXML private TableColumn<AdminFriendNetworkRowDto, String> accountId;
    @FXML private TableColumn<AdminFriendNetworkRowDto, String> fullName;
    @FXML private TableColumn<AdminFriendNetworkRowDto, String> createdAt;
    @FXML private TableColumn<AdminFriendNetworkRowDto, Integer> directFriends;
    @FXML private TableColumn<AdminFriendNetworkRowDto, AdminFriendNetworkRowDto> extendedFriends;

    private final PauseTransition filterDebounce = new PauseTransition(Duration.millis(250));
    private AsyncViewLoader<QueryKey, AdminFriendNetworkResponse> tableLoader;
    private AsyncViewLoader<Integer, AdminMonthlySeriesDto> chartLoader;

    @FXML
    private void initialize() {
        AnalyticsTable.bind(accountId, FriendNetworkController::displayAccountId);
        AnalyticsTable.bind(fullName, AdminFriendNetworkRowDto::fullName);
        AnalyticsTable.bind(createdAt, row -> AnalyticsTable.formatInstant(row.createdAt()));
        AnalyticsTable.bind(directFriends, AdminFriendNetworkRowDto::directFriends);
        AnalyticsTable.bind(extendedFriends, row -> row);
        extendedFriends.setCellFactory(column -> new ReachCell());

        filterDebounce.setOnFinished(event -> reloadNetwork());
        tableLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                res -> res == null,
                this::onNetworkState
        );
        chartLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                series -> series == null,
                this::onChartState
        );

        filtersController.configure(null, Counts.DIRECT_FRIENDS, this::onFiltersChanged);
        chartController.configureLive(MonthlyChartController.Measure.FRIENDSHIPS, this::loadMonthlyChart, null);

        if (!analyticsService().isLiveBackend()) {
            loadMonthlyChart(null);
            reloadNetwork();
        } else {
            currentAccounts.setText("0");
            connectedAccounts.setText("0");
            networkCount.setVisible(false);
            networkCount.setManaged(false);
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        if (analyticsService().isLiveBackend()) {
            loadMonthlyChart(chartController.selectedYear());
            reloadNetwork();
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
        if (!analyticsService().isLiveBackend()) {
            reloadNetwork();
            return;
        }
        filterDebounce.playFromStart();
    }

    private void loadMonthlyChart(Integer year) {
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            chartController.applySeries(service.getMonthlyFriendAcceptances(year).join());
            return;
        }
        chartLoader.load(year == null ? 0 : year, () -> service.getMonthlyFriendAcceptances(year));
    }

    private void reloadNetwork() {
        filterDebounce.stop();
        Integer threshold = filtersController.thresholdValue();
        ComparisonOperator operator = threshold == null ? null : filtersController.comparisonOperator();
        QueryKey key = new QueryKey(
                filtersController.nameQuery(),
                operator,
                threshold,
                filtersController.sortBy(),
                filtersController.sortDir()
        );
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            AdminFriendNetworkResponse response = service.listFriendNetwork(
                    key.name(), key.operator(), key.threshold(), key.sortBy(), key.sortDir(), 0, PAGE_SIZE
            ).join();
            onNetworkState(ViewLoadState.content(response));
            return;
        }
        tableLoader.load(key, () -> service.listFriendNetwork(
                key.name(), key.operator(), key.threshold(), key.sortBy(), key.sortDir(), 0, PAGE_SIZE));
    }

    private void onNetworkState(ViewLoadState<AdminFriendNetworkResponse> state) {
        AdminFriendNetworkResponse response = state.data();
        if (response != null) {
            currentAccounts.setText(Long.toString(response.currentAccounts()));
            connectedAccounts.setText(Long.toString(response.connectedAccounts()));
            networkRows.getItems().setAll(response.page().items());
            long totalFiltered = response.page().totalItems();
            networkCount.setText(totalFiltered + " kết quả");
            boolean filtered = totalFiltered != response.currentAccounts();
            networkCount.setVisible(filtered);
            networkCount.setManaged(filtered);
            return;
        }
        if (state.status() == ViewLoadStatus.RETRYABLE_ERROR || state.status() == ViewLoadStatus.DISCONNECTED) {
            networkRows.getItems().clear();
            String message = state.failure() == null ? "Không tải được dữ liệu." : state.failure().message();
            networkCount.setText(message);
            networkCount.setVisible(true);
            networkCount.setManaged(true);
        }
    }

    private void onChartState(ViewLoadState<AdminMonthlySeriesDto> state) {
        if (state.data() != null) {
            chartController.applySeries(state.data());
        }
    }

    private static String displayAccountId(AdminFriendNetworkRowDto row) {
        UUID id = row.userId();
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
            String name,
            ComparisonOperator operator,
            Integer threshold,
            String sortBy,
            SortDirection sortDir
    ) {
    }

    private static final class ReachCell extends TableCell<AdminFriendNetworkRowDto, AdminFriendNetworkRowDto> {
        private final Label count = new Label();
        private final ProgressBar ratio = new ProgressBar(0);
        private final Tooltip details = new Tooltip();
        private final HBox content = new HBox(12, count, ratio);

        private ReachCell() {
            count.getStyleClass().add("admin-analytics-ratio-count");
            ratio.getStyleClass().add("admin-friend-ratio");
            ratio.setFocusTraversable(false);
            content.setAlignment(Pos.CENTER_LEFT);
            setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        }

        @Override
        protected void updateItem(AdminFriendNetworkRowDto row, boolean empty) {
            super.updateItem(row, empty);
            if (empty || row == null) {
                setGraphic(null);
                setTooltip(null);
                setAccessibleText(null);
                return;
            }
            count.setText(Integer.toString(row.extendedFriends()));
            ratio.setProgress(row.extendedFriends() == 0
                    ? 0
                    : (double) row.directFriends() / row.extendedFriends());
            String description = row.extendedFriends() + " bạn mở rộng, gồm " + row.directFriends() + " bạn trực tiếp";
            details.setText(description);
            setTooltip(details);
            setAccessibleText(description);
            setGraphic(content);
        }
    }
}
