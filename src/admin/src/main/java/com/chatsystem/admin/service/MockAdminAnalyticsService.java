package com.chatsystem.admin.service;

import com.chatsystem.admin.mock.UserManagementFixtures;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkRowDto;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockActivity;
import com.chatsystem.desktop.mock.model.MockLoginLog;
import com.chatsystem.desktop.mock.model.MockMonthlyStatistics;
import com.chatsystem.desktop.mock.model.MockSpamReport;
import com.chatsystem.desktop.mock.model.MockUser;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Deterministic offline mock implementation backed by {@link MockData} and {@link UserManagementFixtures}. */
public final class MockAdminAnalyticsService implements AdminAnalyticsService {
    private final MockData data = MockData.create();

    @Override
    public CompletableFuture<AdminOverviewDto> getOverview(Integer year) {
        int targetYear = year == null ? data.snapshotDate().getYear() : year;
        List<MockMonthlyStatistics> monthly = data.monthlyStatistics(targetYear);
        List<MonthlyCountPointDto> registrations = monthly.stream()
                .map(stat -> new MonthlyCountPointDto(targetYear, stat.month().getMonthValue(), stat.registrations()))
                .toList();
        List<MonthlyCountPointDto> activeUsers = monthly.stream()
                .map(stat -> new MonthlyCountPointDto(targetYear, stat.month().getMonthValue(), stat.activeUsers()))
                .toList();
        long onlineUsers = data.users().stream()
                .filter(user -> user.presence() == MockUser.Presence.ONLINE)
                .count();
        long pendingSpam = data.spamReports().stream()
                .filter(report -> report.status() == MockSpamReport.Status.PENDING)
                .count();
        List<AdminRecentSpamReportDto> recentReports = data.spamReports().stream()
                .sorted(Comparator.comparing(MockSpamReport::createdAt).reversed())
                .limit(AdminOverviewDto.MAX_RECENT_ITEMS)
                .map(report -> toRecentReportDto(report, data))
                .toList();
        List<AdminLoginHistoryItemDto> recentLogins = data.loginLogs().stream()
                .sorted(Comparator.comparing(MockLoginLog::loggedInAt).reversed())
                .limit(AdminOverviewDto.MAX_RECENT_ITEMS)
                .map(log -> MockAdminUserManagementService.toLoginHistoryDto(log, data.user(log.userId())))
                .toList();

        return CompletableFuture.completedFuture(new AdminOverviewDto(
                data.users().size(),
                onlineUsers,
                data.groups().size(),
                pendingSpam,
                targetYear,
                data.snapshotDate(),
                registrations,
                activeUsers,
                recentReports,
                recentLogins
        ));
    }

    @Override
    public CompletableFuture<OffsetPage<AdminRegistrationRowDto>> listRegistrations(
            LocalDate from,
            LocalDate to,
            String name,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        String queryName = normalizeQuery(name);
        Comparator<MockUser> comparator = userComparator(sortBy, sortDir);

        List<AdminRegistrationRowDto> matched = data.users().stream()
                .filter(user -> {
                    LocalDate createdDate = user.createdAt().atZone(MockData.DISPLAY_ZONE).toLocalDate();
                    return !createdDate.isBefore(from) && !createdDate.isAfter(to);
                })
                .filter(user -> queryName.isEmpty() || user.fullName().toLowerCase(Locale.ROOT).contains(queryName))
                .sorted(comparator)
                .map(MockAdminAnalyticsService::toRegistrationRow)
                .toList();

        return CompletableFuture.completedFuture(slicePage(matched, page, size));
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyRegistrations(Integer year) {
        int targetYear = year == null ? data.snapshotDate().getYear() : year;
        List<MonthlyCountPointDto> points = data.monthlyStatistics(targetYear).stream()
                .map(stat -> new MonthlyCountPointDto(targetYear, stat.month().getMonthValue(), stat.registrations()))
                .toList();
        return CompletableFuture.completedFuture(
                new AdminMonthlySeriesDto(targetYear, data.snapshotDate(), data.availableYears(), points)
        );
    }

    @Override
    public CompletableFuture<AdminFriendNetworkResponse> listFriendNetwork(
            String name,
            ComparisonOperator directFriendsOp,
            Integer directFriendsValue,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        String queryName = normalizeQuery(name);
        Comparator<MockUser> comparator = userComparator(sortBy, sortDir);

        List<MockUser> nonDeleted = UserManagementFixtures.users().stream()
                .filter(user -> user.status() != MockUser.Status.DELETED)
                .toList();
        long currentAccounts = nonDeleted.size();
        long connectedAccounts = nonDeleted.stream()
                .filter(user -> !UserManagementFixtures.friends(user.id()).isEmpty())
                .count();

        List<AdminFriendNetworkRowDto> matched = nonDeleted.stream()
                .sorted(comparator)
                .filter(user -> queryName.isEmpty() || user.fullName().toLowerCase(Locale.ROOT).contains(queryName))
                .map(MockAdminAnalyticsService::toFriendNetworkRow)
                .filter(row -> matchesThreshold(row.directFriends(), directFriendsOp, directFriendsValue))
                .toList();

        return CompletableFuture.completedFuture(
                new AdminFriendNetworkResponse(currentAccounts, connectedAccounts, slicePage(matched, page, size))
        );
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyFriendAcceptances(Integer year) {
        int targetYear = year == null ? data.snapshotDate().getYear() : year;
        List<YearMonth> acceptances = UserManagementFixtures.friendshipAcceptances();
        List<MonthlyCountPointDto> points = IntStream.rangeClosed(1, MonthlyCountPointDto.MONTHS_IN_YEAR)
                .mapToObj(month -> {
                    YearMonth period = YearMonth.of(targetYear, month);
                    long count = acceptances.stream().filter(period::equals).count();
                    return new MonthlyCountPointDto(targetYear, month, count);
                })
                .toList();
        return CompletableFuture.completedFuture(
                new AdminMonthlySeriesDto(targetYear, data.snapshotDate(), data.availableYears(), points)
        );
    }

    @Override
    public CompletableFuture<OffsetPage<AdminActivityRowDto>> listActivity(
            LocalDate from,
            LocalDate to,
            String name,
            ActivityMetric metric,
            ComparisonOperator metricOp,
            Integer metricValue,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        String queryName = normalizeQuery(name);
        Comparator<MockUser> comparator = userComparator(sortBy, sortDir);

        List<AdminActivityRowDto> matched = data.activities(from, to).stream()
                .filter(row -> row.appOpens() > 0 || row.peopleChattedWith() > 0 || row.groupsChattedIn() > 0)
                .filter(row -> {
                    MockUser user = data.user(row.userId());
                    return queryName.isEmpty() || user.fullName().toLowerCase(Locale.ROOT).contains(queryName);
                })
                .filter(row -> matchesThreshold(readActivityMetric(row, metric), metricOp, metricValue))
                .sorted(Comparator.comparing(row -> data.user(row.userId()), comparator))
                .map(row -> toActivityRow(data.user(row.userId()), row))
                .toList();

        return CompletableFuture.completedFuture(slicePage(matched, page, size));
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyActiveUsers(Integer year) {
        int targetYear = year == null ? data.snapshotDate().getYear() : year;
        List<MonthlyCountPointDto> points = data.monthlyStatistics(targetYear).stream()
                .map(stat -> new MonthlyCountPointDto(targetYear, stat.month().getMonthValue(), stat.activeUsers()))
                .toList();
        return CompletableFuture.completedFuture(
                new AdminMonthlySeriesDto(targetYear, data.snapshotDate(), data.availableYears(), points)
        );
    }

    @Override
    public boolean isLiveBackend() {
        return false;
    }

    private static String normalizeQuery(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    private static Comparator<MockUser> userComparator(String sortBy, SortDirection sortDir) {
        Comparator<MockUser> comparator = "fullName".equals(sortBy)
                ? Comparator.comparing(MockUser::fullName, Collator.getInstance(Locale.of("vi", "VN")))
                : Comparator.comparing(MockUser::createdAt);
        if (sortDir == SortDirection.DESC) {
            comparator = comparator.reversed();
        }
        return comparator.thenComparing(MockUser::id);
    }

    private static boolean matchesThreshold(int actual, ComparisonOperator op, Integer threshold) {
        if (threshold == null) {
            return true;
        }
        ComparisonOperator resolved = op == null ? ComparisonOperator.EQ : op;
        return switch (resolved) {
            case EQ -> actual == threshold;
            case LT -> actual < threshold;
            case GT -> actual > threshold;
        };
    }

    private static int readActivityMetric(MockActivity row, ActivityMetric metric) {
        if (metric == null) {
            return row.appOpens();
        }
        return switch (metric) {
            case APP_OPENS -> row.appOpens();
            case PEOPLE_CHATTED -> row.peopleChattedWith();
            case GROUPS_CHATTED -> row.groupsChattedIn();
        };
    }

    private static <T> OffsetPage<T> slicePage(List<T> all, int page, int size) {
        int fromIndex = Math.min(page * size, all.size());
        int toIndex = Math.min(fromIndex + size, all.size());
        return OffsetPage.of(all.subList(fromIndex, toIndex), page, size, all.size());
    }

    private static AdminRecentSpamReportDto toRecentReportDto(MockSpamReport report, MockData data) {
        MockUser reported = data.user(report.reportedUserId());
        MockUser reporter = data.user(report.reporterId());
        UUID reportUuid = UUID.nameUUIDFromBytes(("mock-spam:" + report.id()).getBytes(StandardCharsets.UTF_8));
        SpamReviewStatus status = report.status() == MockSpamReport.Status.PENDING
                ? SpamReviewStatus.PENDING
                : SpamReviewStatus.REVIEWED;
        return new AdminRecentSpamReportDto(
                reportUuid,
                MockAdminUserDirectoryService.idForMockUser(reported.id()),
                reported.username(),
                MockAdminUserDirectoryService.idForMockUser(reporter.id()),
                reporter.username(),
                report.createdAt(),
                status
        );
    }

    private static AdminRegistrationRowDto toRegistrationRow(MockUser user) {
        UUID uuid = MockAdminUserDirectoryService.idForMockUser(user.id());
        return new AdminRegistrationRowDto(
                uuid,
                uuid,
                user.username(),
                user.fullName(),
                user.email(),
                AccountStatus.valueOf(user.status().name()),
                user.createdAt()
        );
    }

    private static AdminFriendNetworkRowDto toFriendNetworkRow(MockUser user) {
        List<MockUser> direct = UserManagementFixtures.friends(user.id());
        long extended = Stream.concat(
                        direct.stream(),
                        direct.stream().flatMap(friend -> UserManagementFixtures.friends(friend.id()).stream()))
                .map(MockUser::id)
                .filter(id -> !id.equals(user.id()) && !UserManagementFixtures.hasBlockBetween(user.id(), id))
                .distinct()
                .count();
        return new AdminFriendNetworkRowDto(
                MockAdminUserDirectoryService.idForMockUser(user.id()),
                user.username(),
                user.fullName(),
                user.createdAt(),
                direct.size(),
                (int) extended
        );
    }

    private static AdminActivityRowDto toActivityRow(MockUser user, MockActivity activity) {
        UUID uuid = MockAdminUserDirectoryService.idForMockUser(user.id());
        return new AdminActivityRowDto(
                uuid,
                uuid,
                user.username(),
                user.fullName(),
                user.createdAt(),
                activity.appOpens(),
                activity.peopleChattedWith(),
                activity.groupsChattedIn()
        );
    }
}
