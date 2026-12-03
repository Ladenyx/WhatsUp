package com.chatsystem.admin.service;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import java.time.LocalDate;
import java.util.concurrent.CompletableFuture;

/** Admin App boundary for Dashboard Overview ({@code A-SCR-02}) and registration analytics ({@code A-12}, {@code A-13}). */
public interface AdminAnalyticsService {
    CompletableFuture<AdminOverviewDto> getOverview(Integer year);

    CompletableFuture<OffsetPage<AdminRegistrationRowDto>> listRegistrations(
            LocalDate from,
            LocalDate to,
            String name,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    );

    CompletableFuture<AdminMonthlySeriesDto> getMonthlyRegistrations(Integer year);

    boolean isLiveBackend();
}
