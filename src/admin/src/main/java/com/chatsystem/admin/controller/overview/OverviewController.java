package com.chatsystem.admin.controller.overview;

import com.chatsystem.admin.AdminApplication;
import com.chatsystem.admin.AdminViews;
import com.chatsystem.admin.service.AdminAnalyticsService;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import com.chatsystem.desktop.async.AsyncViewLoader;
import com.chatsystem.desktop.async.ViewLoadState;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewController;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.desktop.skeleton.AdminKpiStripSkeleton;
import com.chatsystem.desktop.skeleton.ChartSkeleton;
import com.chatsystem.desktop.skeleton.StateContentPane;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.fxml.FXML;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

public final class OverviewController implements ViewController {
    private static final String REGISTRATIONS_LABEL = "Đăng ký mới";
    private static final String ACTIVE_USERS_LABEL = "Người dùng duy nhất mở ứng dụng";
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(MockData.DISPLAY_ZONE);

    @FXML private StackPane overviewHost;
    @FXML private VBox overviewContent;
    @FXML private Button totalUsersCard;
    @FXML private Button onlineUsersCard;
    @FXML private Button totalGroupsCard;
    @FXML private Button pendingSpamCard;
    @FXML private Label totalUsersValue;
    @FXML private Label onlineUsersValue;
    @FXML private Region onlineIndicator;
    @FXML private Label totalGroupsValue;
    @FXML private Label pendingSpamValue;
    @FXML private Label trendTitle;
    @FXML private Label registrationsLegend;
    @FXML private Label activityLegend;
    @FXML private LineChart<String, Number> monthlyTrend;
    @FXML private TableView<AdminRecentSpamReportDto> recentReports;
    @FXML private TableColumn<AdminRecentSpamReportDto, String> reportedAccount;
    @FXML private TableColumn<AdminRecentSpamReportDto, String> reporterAccount;
    @FXML private TableColumn<AdminRecentSpamReportDto, String> reportedAt;
    @FXML private TableView<AdminLoginHistoryItemDto> recentLogins;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loginUsername;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loginFullName;
    @FXML private TableColumn<AdminLoginHistoryItemDto, String> loggedInAt;

    private final SimpleBooleanProperty reducedMotion = new SimpleBooleanProperty(false);
    private StateContentPane statePane;
    private AsyncViewLoader<String, AdminOverviewDto> overviewLoader;
    private ViewNavigator navigator;
    private String totalUsersBaseText;
    private String onlineUsersBaseText;
    private String totalGroupsBaseText;
    private String pendingSpamBaseText;

    @FXML
    private void initialize() {
        totalUsersBaseText = totalUsersCard.getAccessibleText();
        onlineUsersBaseText = onlineUsersCard.getAccessibleText();
        totalGroupsBaseText = totalGroupsCard.getAccessibleText();
        pendingSpamBaseText = pendingSpamCard.getAccessibleText();
        onlineIndicator.managedProperty().bind(onlineIndicator.visibleProperty());

        configureTables();
        statePane = new StateContentPane(overviewContent, buildSkeleton(), reducedMotion);
        statePane.setOnRetry(this::reloadOverview);
        overviewHost.getChildren().setAll(statePane);

        overviewLoader = new AsyncViewLoader<>(
                () -> AdminApplication.getServices().sessionStore().sessionToken().orElse(""),
                dto -> dto == null,
                this::onOverviewState
        );
        if (!analyticsService().isLiveBackend()) {
            reloadOverview();
        }
    }

    @Override
    public void onEnter(ViewNavigator navigator, View view) {
        this.navigator = navigator;
        reducedMotion.bind(navigator.themes().reducedMotionProperty());
        if (analyticsService().isLiveBackend()) {
            reloadOverview();
        }
    }

    @Override
    public void onLeave() {
        if (overviewLoader != null) {
            overviewLoader.cancelCurrent();
        }
    }

    private void configureTables() {
        reportedAccount.setCellValueFactory(row ->
                new ReadOnlyStringWrapper("@" + row.getValue().reportedUsername()));
        reporterAccount.setCellValueFactory(row ->
                new ReadOnlyStringWrapper("@" + row.getValue().reporterUsername()));
        reportedAt.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(DATE_TIME.format(row.getValue().receivedAt())));
        recentReports.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        loginUsername.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(row.getValue().username() == null ? "—" : row.getValue().username()));
        loginFullName.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(row.getValue().fullName() == null
                        ? "Tài khoản đã xóa vĩnh viễn"
                        : row.getValue().fullName()));
        loggedInAt.setCellValueFactory(row ->
                new ReadOnlyStringWrapper(DATE_TIME.format(row.getValue().loggedInAt())));
        recentLogins.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    private void reloadOverview() {
        AdminAnalyticsService service = analyticsService();
        if (!service.isLiveBackend()) {
            AdminOverviewDto snapshot = service.getOverview(null).join();
            onOverviewState(ViewLoadState.content(snapshot));
            return;
        }
        overviewLoader.load("overview", () -> service.getOverview(null));
    }

    private void onOverviewState(ViewLoadState<AdminOverviewDto> state) {
        statePane.apply(state);
        if (state.data() != null) {
            renderOverview(state.data());
        }
    }

    private void renderOverview(AdminOverviewDto overview) {
        showCount(totalUsersCard, totalUsersBaseText, totalUsersValue, overview.totalUsers());
        showCount(onlineUsersCard, onlineUsersBaseText, onlineUsersValue, overview.onlineUsers());
        onlineIndicator.setVisible(overview.onlineUsers() > 0);
        showCount(totalGroupsCard, totalGroupsBaseText, totalGroupsValue, overview.totalGroups());
        showCount(pendingSpamCard, pendingSpamBaseText, pendingSpamValue, overview.pendingSpamReports());

        showTrend(overview.year(), overview.monthlyRegistrations(), overview.monthlyActiveUsers());
        recentReports.getItems().setAll(overview.recentSpamReports());
        recentLogins.getItems().setAll(overview.recentLogins());
    }

    private static void showCount(Button card, String baseText, Label valueLabel, long count) {
        valueLabel.setText(Long.toString(count));
        card.setAccessibleText(baseText + ", " + count);
    }

    private void showTrend(
            int year,
            List<MonthlyCountPointDto> registrationPoints,
            List<MonthlyCountPointDto> activePoints
    ) {
        trendTitle.setText("Đăng ký và hoạt động · " + year);
        registrationsLegend.setText(REGISTRATIONS_LABEL);
        activityLegend.setText(ACTIVE_USERS_LABEL);

        XYChart.Series<String, Number> registrations = new XYChart.Series<>();
        registrations.setName(REGISTRATIONS_LABEL);
        XYChart.Series<String, Number> activeUsers = new XYChart.Series<>();
        activeUsers.setName(ACTIVE_USERS_LABEL);

        int maximum = 0;
        for (int index = 0; index < registrationPoints.size(); index++) {
            MonthlyCountPointDto reg = registrationPoints.get(index);
            MonthlyCountPointDto act = activePoints.get(index);
            int regCount = (int) reg.count();
            int actCount = (int) act.count();
            maximum = Math.max(maximum, Math.max(regCount, actCount));

            String label = "T" + reg.month();
            XYChart.Data<String, Number> regData = new XYChart.Data<>(label, regCount);
            XYChart.Data<String, Number> actData = new XYChart.Data<>(label, actCount);
            Tooltip tooltip = new Tooltip("Tháng " + reg.month() + "/" + year
                    + "\n" + REGISTRATIONS_LABEL + " · " + regCount
                    + "\n" + ACTIVE_USERS_LABEL + " · " + actCount);
            for (var point : List.of(regData, actData)) {
                StackPane symbol = new StackPane();
                point.setNode(symbol);
                Tooltip.install(symbol, tooltip);
            }
            registrations.getData().add(regData);
            activeUsers.getData().add(actData);
        }

        NumberAxis axis = (NumberAxis) monthlyTrend.getYAxis();
        int tickUnit = Math.max(1, (maximum + 3) / 4);
        int headroom = Math.max(1, (maximum + 4) / 5);
        axis.setTickUnit(tickUnit);
        axis.setUpperBound(((maximum + headroom + tickUnit - 1) / tickUnit) * tickUnit);
        monthlyTrend.getData().setAll(List.of(registrations, activeUsers));
    }

    private static VBox buildSkeleton() {
        VBox skeleton = new VBox(16, new AdminKpiStripSkeleton(), new ChartSkeleton());
        skeleton.getStyleClass().add("admin-overview-content");
        skeleton.setMinWidth(0);
        return skeleton;
    }

    private static AdminAnalyticsService analyticsService() {
        return AdminApplication.getServices().adminAnalyticsService();
    }

    @FXML
    private void openUsers() {
        navigator.navigate(AdminViews.USERS);
    }

    @FXML
    private void openGroups() {
        navigator.navigate(AdminViews.GROUPS);
    }

    @FXML
    private void openSpam() {
        navigator.navigate(AdminViews.SPAM);
    }

    @FXML
    private void openLoginLogs() {
        navigator.navigate(AdminViews.LOGIN_LOGS);
    }

    @FXML
    private void openRegistrations() {
        navigator.navigate(AdminViews.REGISTRATIONS);
    }

    @FXML
    private void openActivity() {
        navigator.navigate(AdminViews.ACTIVITY);
    }
}
