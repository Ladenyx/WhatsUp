package com.chatsystem.admin.service;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockLoginLog;
import com.chatsystem.desktop.mock.model.MockMonthlyStatistics;
import com.chatsystem.desktop.mock.model.MockSpamReport;
import com.chatsystem.desktop.mock.model.MockUser;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Deterministic offline mock implementation backed by {@link MockData}. */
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
        String queryName = name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
        Comparator<MockUser> comparator = "fullName".equals(sortBy)
                ? Comparator.comparing(MockUser::fullName, Collator.getInstance(Locale.of("vi", "VN")))
                : Comparator.comparing(MockUser::createdAt);
        if (sortDir == SortDirection.DESC) {
            comparator = comparator.reversed();
        }
        comparator = comparator.thenComparing(MockUser::id);

        List<AdminRegistrationRowDto> matched = data.users().stream()
                .filter(user -> {
                    LocalDate createdDate = user.createdAt().atZone(MockData.DISPLAY_ZONE).toLocalDate();
                    return !createdDate.isBefore(from) && !createdDate.isAfter(to);
                })
                .filter(user -> queryName.isEmpty() || user.fullName().toLowerCase(Locale.ROOT).contains(queryName))
                .sorted(comparator)
                .map(MockAdminAnalyticsService::toRegistrationRow)
                .toList();

        int fromIndex = Math.min(page * size, matched.size());
        int toIndex = Math.min(fromIndex + size, matched.size());
        return CompletableFuture.completedFuture(
                OffsetPage.of(matched.subList(fromIndex, toIndex), page, size, matched.size())
        );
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
    public boolean isLiveBackend() {
        return false;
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
}
