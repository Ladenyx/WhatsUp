package com.chatsystem.server.admin;

import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import java.time.LocalDate;
import java.util.List;

/** Persistence port for Admin overview KPIs and analytics queries ({@code A-SCR-02}, {@code A-12}–{@code A-16}). */
public interface AdminAnalyticsRepository {
    long countUsers();

    long countGroups();

    long countPendingSpamReports();

    List<AdminRecentSpamReportDto> findRecentSpamReports(int limit);

    List<MonthlyCountPointDto> findMonthlyRegistrations(int year);

    List<MonthlyCountPointDto> findMonthlyActiveUsers(int year);

    List<MonthlyCountPointDto> findMonthlyFriendAcceptances(int year);

    List<Integer> findAvailableRegistrationYears(int currentYear);

    List<Integer> findAvailableActivityYears(int currentYear);

    List<Integer> findAvailableFriendshipYears(int currentYear);

    OffsetPage<AdminRegistrationRowDto> findRegistrations(
            LocalDate from,
            LocalDate to,
            String name,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    );

    AdminFriendNetworkResponse findFriendNetwork(
            String name,
            ComparisonOperator directFriendsOp,
            Integer directFriendsValue,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    );

    OffsetPage<AdminActivityRowDto> findActivity(
            LocalDate from,
            LocalDate to,
            String name,
            ActivityMetric metric,
            ComparisonOperator metricOp,
            Integer metricValue,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    );
}
