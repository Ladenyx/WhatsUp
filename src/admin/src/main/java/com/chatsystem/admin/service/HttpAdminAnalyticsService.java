package com.chatsystem.admin.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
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

/** Live REST client for Admin Overview and registration analytics endpoints. */
public final class HttpAdminAnalyticsService implements AdminAnalyticsService {
    private static final String OVERVIEW_PATH = ApiHeaders.API_V1_PREFIX + "/admin/overview";
    private static final String REGISTRATIONS_PATH = ApiHeaders.API_V1_PREFIX + "/admin/analytics/registrations";
    private static final String REGISTRATIONS_MONTHLY_PATH = REGISTRATIONS_PATH + "/monthly";
    private static final TypeReference<OffsetPage<AdminRegistrationRowDto>> REGISTRATION_PAGE_TYPE =
            new TypeReference<>() {};

    private final RestApiClient restApiClient;

    public HttpAdminAnalyticsService(RestApiClient restApiClient) {
        this.restApiClient = Objects.requireNonNull(restApiClient, "restApiClient");
    }

    @Override
    public CompletableFuture<AdminOverviewDto> getOverview(Integer year) {
        String path = year == null ? OVERVIEW_PATH : OVERVIEW_PATH + "?year=" + year;
        return restApiClient.getAsync(path, AdminOverviewDto.class);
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
        String path = year == null ? REGISTRATIONS_MONTHLY_PATH : REGISTRATIONS_MONTHLY_PATH + "?year=" + year;
        return restApiClient.getAsync(path, AdminMonthlySeriesDto.class);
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
        if (name != null && !name.isBlank()) {
            path.append("&name=").append(encode(name.strip()));
        }
        return path.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
