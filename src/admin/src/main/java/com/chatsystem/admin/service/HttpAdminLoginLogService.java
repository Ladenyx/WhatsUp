package com.chatsystem.admin.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.desktop.client.RestApiClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import tools.jackson.core.type.TypeReference;

/** Live REST client for {@code GET /api/v1/admin/login-logs} ({@code A-07}). */
public final class HttpAdminLoginLogService implements AdminLoginLogService {
    private static final String LOGS_PATH = ApiHeaders.API_V1_PREFIX + "/admin/login-logs";
    private static final TypeReference<CursorPage<AdminLoginHistoryItemDto>> PAGE_TYPE = new TypeReference<>() {};

    private final RestApiClient restApiClient;

    public HttpAdminLoginLogService(RestApiClient restApiClient) {
        this.restApiClient = Objects.requireNonNull(restApiClient, "restApiClient");
    }

    @Override
    public CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> listGlobalLogs(int limit, String cursor) {
        return restApiClient.getAsync(buildPathWithQuery(limit, cursor), PAGE_TYPE);
    }

    @Override
    public boolean isLiveBackend() {
        return true;
    }

    static String buildPathWithQuery(int limit, String cursor) {
        StringBuilder path = new StringBuilder(LOGS_PATH).append("?limit=").append(limit);
        if (cursor != null && !cursor.isBlank()) {
            path.append("&cursor=").append(URLEncoder.encode(cursor.strip(), StandardCharsets.UTF_8));
        }
        return path.toString();
    }
}
