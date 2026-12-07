package com.chatsystem.admin.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.desktop.client.RestApiClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import tools.jackson.core.type.TypeReference;

/** Live REST client for Admin Overview and analytics endpoints ({@code A-12}–{@code A-16}). */
public final class HttpAdminAnalyticsService implements AdminAnalyticsService {
    private static final String OVERVIEW_PATH = ApiHeaders.API_V1_PREFIX + "/admin/overview";
    private static final String REGISTRATIONS_PATH = ApiHeaders.API_V1_PREFIX + "/admin/analytics/registrations";
    private static final String FRIEND_NETWORK_PATH = ApiHeaders.API_V1_PREFIX + "/admin/analytics/friend-network";
    private static final String ACTIVITY_PATH = ApiHeaders.API_V1_PREFIX + "/admin/analytics/activity";
    private static final TypeReference<OffsetPage<AdminRegistrationRowDto>> REGISTRATION_PAGE_TYPE =
            new TypeReference<>() {};
    private static final TypeReference<OffsetPage<AdminActivityRowDto>> ACTIVITY_PAGE_TYPE =
            new TypeReference<>() {};

    private final RestApiClient restApiClient;

    public HttpAdminAnalyticsService(RestApiClient restApiClient) {
        this.restApiClient = Objects.requireNonNull(restApiClient, "restApiClient");
    }

    @Override
    public CompletableFuture<AdminOverviewDto> getOverview(Integer year) {
        return restApiClient.getAsync(withOptionalYear(OVERVIEW_PATH, year), AdminOverviewDto.class);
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
        return restApiClient.getAsync(
                registrationsPath(from, to, name, sortBy, sortDir, page, size),
                REGISTRATION_PAGE_TYPE
        );
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyRegistrations(Integer year) {
        return restApiClient.getAsync(withOptionalYear(REGISTRATIONS_PATH + "/monthly", year), AdminMonthlySeriesDto.class);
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
        return restApiClient.getAsync(
                friendNetworkPath(name, directFriendsOp, directFriendsValue, sortBy, sortDir, page, size),
                AdminFriendNetworkResponse.class
        );
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyFriendAcceptances(Integer year) {
        return restApiClient.getAsync(
                withOptionalYear(FRIEND_NETWORK_PATH + "/monthly", year),
                AdminMonthlySeriesDto.class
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
        return restApiClient.getAsync(
                activityPath(from, to, name, metric, metricOp, metricValue, sortBy, sortDir, page, size),
                ACTIVITY_PAGE_TYPE
        );
    }

    @Override
    public CompletableFuture<AdminMonthlySeriesDto> getMonthlyActiveUsers(Integer year) {
        return restApiClient.getAsync(withOptionalYear(ACTIVITY_PATH + "/monthly", year), AdminMonthlySeriesDto.class);
    }

    @Override
    public boolean isLiveBackend() {
        return true;
    }

    static String registrationsPath(
            LocalDate from,
            LocalDate to,
            String name,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        StringBuilder path = new StringBuilder(REGISTRATIONS_PATH)
                .append("?from=").append(Objects.requireNonNull(from, "from"))
                .append("&to=").append(Objects.requireNonNull(to, "to"))
                .append("&sortBy=").append(encode(sortBy == null ? "createdAt" : sortBy))
                .append("&sortDir=").append((sortDir == null ? SortDirection.DESC : sortDir).name())
                .append("&page=").append(page)
                .append("&size=").append(size);
        appendOptionalName(path, name);
        return path.toString();
    }

    static String friendNetworkPath(
            String name,
            ComparisonOperator directFriendsOp,
            Integer directFriendsValue,
            String sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        StringBuilder path = new StringBuilder(FRIEND_NETWORK_PATH)
                .append("?sortBy=").append(encode(sortBy == null ? "createdAt" : sortBy))
                .append("&sortDir=").append((sortDir == null ? SortDirection.DESC : sortDir).name())
                .append("&page=").append(page)
                .append("&size=").append(size);
        appendOptionalName(path, name);
        if (directFriendsValue != null) {
            ComparisonOperator op = directFriendsOp == null ? ComparisonOperator.EQ : directFriendsOp;
            path.append("&directFriendsOp=").append(op.name())
                    .append("&directFriendsValue=").append(directFriendsValue);
        }
        return path.toString();
    }

    static String activityPath(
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
        StringBuilder path = new StringBuilder(ACTIVITY_PATH)
                .append("?from=").append(Objects.requireNonNull(from, "from"))
                .append("&to=").append(Objects.requireNonNull(to, "to"))
                .append("&sortBy=").append(encode(sortBy == null ? "createdAt" : sortBy))
                .append("&sortDir=").append((sortDir == null ? SortDirection.DESC : sortDir).name())
                .append("&page=").append(page)
                .append("&size=").append(size);
        appendOptionalName(path, name);
        if (metricValue != null) {
            ActivityMetric resolvedMetric = metric == null ? ActivityMetric.APP_OPENS : metric;
            ComparisonOperator op = metricOp == null ? ComparisonOperator.EQ : metricOp;
            path.append("&metric=").append(resolvedMetric.name())
                    .append("&metricOp=").append(op.name())
                    .append("&metricValue=").append(metricValue);
        }
        return path.toString();
    }

    private static String withOptionalYear(String base, Integer year) {
        return year == null ? base : base + "?year=" + year;
    }

    private static void appendOptionalName(StringBuilder path, String name) {
        if (name != null && !name.isBlank()) {
            path.append("&name=").append(encode(name.strip()));
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
