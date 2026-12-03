package com.chatsystem.admin.service;

import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import java.time.LocalDate;
import java.util.concurrent.CompletableFuture;

/** Admin App boundary for Overview ({@code A-SCR-02}) and analytics ({@code A-12}–{@code A-16}). */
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

    CompletableFuture<AdminFriendNetworkResponse> listFriendNetwork(
            String name,
            ComparisonOperator directFriendsOp,
            Integer directFriendsValue,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    );

    CompletableFuture<AdminMonthlySeriesDto> getMonthlyFriendAcceptances(Integer year);

    CompletableFuture<OffsetPage<AdminActivityRowDto>> listActivity(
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
    );

    CompletableFuture<AdminMonthlySeriesDto> getMonthlyActiveUsers(Integer year);

    boolean isLiveBackend();
}
