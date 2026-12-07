package com.chatsystem.server.admin;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes Admin Overview Dashboard ({@code A-SCR-02}) and analytics endpoints ({@code A-12}–{@code A-16}). */
@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/admin")
public class AdminAnalyticsController {
    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 2100;

    private final AdminAnalyticsRepository analyticsRepository;
    private final AdminLoginLogRepository loginLogRepository;
    private final PresenceService presenceService;
    private final Clock clock;

    public AdminAnalyticsController(
            AdminAnalyticsRepository analyticsRepository,
            AdminLoginLogRepository loginLogRepository,
            PresenceService presenceService,
            Clock clock
    ) {
        this.analyticsRepository = Objects.requireNonNull(analyticsRepository, "analyticsRepository");
        this.loginLogRepository = Objects.requireNonNull(loginLogRepository, "loginLogRepository");
        this.presenceService = Objects.requireNonNull(presenceService, "presenceService");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @GetMapping("/overview")
    public AdminOverviewDto getOverview(@RequestParam(required = false) Integer year) {
        LocalDate asOfDate = todayVietnam();
        int targetYear = validateYear(year, asOfDate.getYear());
        List<AdminLoginHistoryItemDto> recentLogins =
                loginLogRepository.findAll(AdminOverviewDto.MAX_RECENT_ITEMS, null).items();

        return new AdminOverviewDto(
                analyticsRepository.countUsers(),
                presenceService.onlineUserCount(),
                analyticsRepository.countGroups(),
                analyticsRepository.countPendingSpamReports(),
                targetYear,
                asOfDate,
                analyticsRepository.findMonthlyRegistrations(targetYear),
                analyticsRepository.findMonthlyActiveUsers(targetYear),
                analyticsRepository.findRecentSpamReports(AdminOverviewDto.MAX_RECENT_ITEMS),
                recentLogins
        );
    }

    @GetMapping("/analytics/registrations")
    public OffsetPage<AdminRegistrationRowDto> listRegistrations(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String name,
            @RequestParam(required = false, defaultValue = "createdAt") String sortBy,
            @RequestParam(required = false, defaultValue = "DESC") String sortDir,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "25") int size
    ) {
        DateWindow window = resolveDateWindow(from, to);
        validatePage(page, size);
        return analyticsRepository.findRegistrations(
                window.from(),
                window.to(),
                name,
                AdminUserSortField.parse(sortBy),
                parseSortDirection(sortDir),
                page,
                size
        );
    }

    @GetMapping("/analytics/registrations/monthly")
    public AdminMonthlySeriesDto getMonthlyRegistrations(@RequestParam(required = false) Integer year) {
        LocalDate asOfDate = todayVietnam();
        int targetYear = validateYear(year, asOfDate.getYear());
        return new AdminMonthlySeriesDto(
                targetYear,
                asOfDate,
                analyticsRepository.findAvailableRegistrationYears(asOfDate.getYear()),
                analyticsRepository.findMonthlyRegistrations(targetYear)
        );
    }

    @GetMapping("/analytics/friend-network")
    public AdminFriendNetworkResponse listFriendNetwork(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String directFriendsOp,
            @RequestParam(required = false) Integer directFriendsValue,
            @RequestParam(required = false, defaultValue = "createdAt") String sortBy,
            @RequestParam(required = false, defaultValue = "DESC") String sortDir,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "25") int size
    ) {
        validatePage(page, size);
        ComparisonOperator op = null;
        if (directFriendsValue != null) {
            validateNonNegative("directFriendsValue", directFriendsValue);
            op = parseOperator("directFriendsOp", directFriendsOp == null ? "EQ" : directFriendsOp);
        } else if (directFriendsOp != null && !directFriendsOp.isBlank()) {
            parseOperator("directFriendsOp", directFriendsOp);
        }
        return analyticsRepository.findFriendNetwork(
                name,
                op,
                directFriendsValue,
                AdminUserSortField.parse(sortBy),
                parseSortDirection(sortDir),
                page,
                size
        );
    }

    @GetMapping("/analytics/friend-network/monthly")
    public AdminMonthlySeriesDto getMonthlyFriendAcceptances(@RequestParam(required = false) Integer year) {
        LocalDate asOfDate = todayVietnam();
        int targetYear = validateYear(year, asOfDate.getYear());
        return new AdminMonthlySeriesDto(
                targetYear,
                asOfDate,
                analyticsRepository.findAvailableFriendshipYears(asOfDate.getYear()),
                analyticsRepository.findMonthlyFriendAcceptances(targetYear)
        );
    }

    @GetMapping("/analytics/activity")
    public OffsetPage<AdminActivityRowDto> listActivity(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String metric,
            @RequestParam(required = false) String metricOp,
            @RequestParam(required = false) Integer metricValue,
            @RequestParam(required = false, defaultValue = "createdAt") String sortBy,
            @RequestParam(required = false, defaultValue = "DESC") String sortDir,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "25") int size
    ) {
        DateWindow window = resolveDateWindow(from, to);
        validatePage(page, size);
        ActivityMetric parsedMetric = null;
        ComparisonOperator parsedOp = null;
        if (metricValue != null) {
            validateNonNegative("metricValue", metricValue);
            parsedMetric = parseMetric(metric == null ? "APP_OPENS" : metric);
            parsedOp = parseOperator("metricOp", metricOp == null ? "EQ" : metricOp);
        } else {
            if (metric != null && !metric.isBlank()) {
                parseMetric(metric);
            }
            if (metricOp != null && !metricOp.isBlank()) {
                parseOperator("metricOp", metricOp);
            }
        }
        return analyticsRepository.findActivity(
                window.from(),
                window.to(),
                name,
                parsedMetric,
                parsedOp,
                metricValue,
                AdminUserSortField.parse(sortBy),
                parseSortDirection(sortDir),
                page,
                size
        );
    }

    @GetMapping("/analytics/activity/monthly")
    public AdminMonthlySeriesDto getMonthlyActiveUsers(@RequestParam(required = false) Integer year) {
        LocalDate asOfDate = todayVietnam();
        int targetYear = validateYear(year, asOfDate.getYear());
        return new AdminMonthlySeriesDto(
                targetYear,
                asOfDate,
                analyticsRepository.findAvailableActivityYears(asOfDate.getYear()),
                analyticsRepository.findMonthlyActiveUsers(targetYear)
        );
    }

    private DateWindow resolveDateWindow(String from, String to) {
        LocalDate today = todayVietnam();
        LocalDate fromDate = from == null || from.isBlank() ? today.minusDays(29) : parseDate("from", from);
        LocalDate toDate = to == null || to.isBlank() ? today : parseDate("to", to);
        if (fromDate.isAfter(toDate)) {
            throw ApiException.validation("from", "INVALID_DATE_RANGE", "Ngày bắt đầu không được lớn hơn ngày kết thúc.");
        }
        return new DateWindow(fromDate, toDate);
    }

    private LocalDate todayVietnam() {
        return LocalDate.now(clock.withZone(AdminUserService.VIETNAM_ZONE));
    }

    private static int validateYear(Integer year, int defaultYear) {
        int resolved = year == null ? defaultYear : year;
        if (resolved < MIN_YEAR || resolved > MAX_YEAR) {
            throw ApiException.validation(
                    "year",
                    "INVALID_YEAR",
                    "Năm thống kê phải nằm trong khoảng " + MIN_YEAR + "–" + MAX_YEAR + "."
            );
        }
        return resolved;
    }

    private static LocalDate parseDate(String field, String raw) {
        try {
            return LocalDate.parse(raw.strip());
        } catch (DateTimeParseException ex) {
            throw ApiException.validation(field, "INVALID_DATE", "Ngày không hợp lệ (định dạng YYYY-MM-DD): " + raw);
        }
    }

    private static void validatePage(int page, int size) {
        if (page < 0) {
            throw ApiException.validation("page", "INVALID_PAGE", "Chỉ số trang (page) phải >= 0.");
        }
        if (size < 1 || size > ApiHeaders.MAX_PAGE_SIZE) {
            throw ApiException.validation(
                    "size",
                    "INVALID_SIZE",
                    "Kích thước trang (size) phải từ 1 đến " + ApiHeaders.MAX_PAGE_SIZE + "."
            );
        }
    }

    private static void validateNonNegative(String field, int value) {
        if (value < 0) {
            throw ApiException.validation(field, "INVALID_THRESHOLD", "Ngưỡng lọc phải >= 0.");
        }
    }

    private static ComparisonOperator parseOperator(String field, String raw) {
        try {
            return ComparisonOperator.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation(field, "INVALID_OPERATOR", "Toán tử lọc không hợp lệ: " + raw);
        }
    }

    private static ActivityMetric parseMetric(String raw) {
        try {
            return ActivityMetric.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("metric", "INVALID_METRIC", "Chỉ số hoạt động không hợp lệ: " + raw);
        }
    }

    private static SortDirection parseSortDirection(String raw) {
        if (raw == null || raw.isBlank()) {
            return SortDirection.DESC;
        }
        try {
            return SortDirection.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("sortDir", "INVALID_SORT_DIR", "Hướng sắp xếp không hợp lệ: " + raw);
        }
    }

    private record DateWindow(LocalDate from, LocalDate to) {
    }
}
