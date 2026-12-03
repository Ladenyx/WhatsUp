package com.chatsystem.server.admin;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import java.time.LocalDate;
import java.util.List;

/** Persistence port for Admin overview KPIs and registration analytics ({@code A-SCR-02}, {@code A-12}, {@code A-13}). */
public interface AdminAnalyticsRepository {
    long countUsers();

    long countGroups();

    long countPendingSpamReports();

    List<AdminRecentSpamReportDto> findRecentSpamReports(int limit);

    List<MonthlyCountPointDto> findMonthlyRegistrations(int year);

    List<MonthlyCountPointDto> findMonthlyActiveUsers(int year);

    List<Integer> findAvailableRegistrationYears(int currentYear);

    OffsetPage<AdminRegistrationRowDto> findRegistrations(
            LocalDate from,
            LocalDate to,
            String name,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    );
}
