package com.chatsystem.admin.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.desktop.client.RestApiClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import tools.jackson.core.type.TypeReference;

/** Live REST client for {@code /api/v1/admin/users/{userId}} lifecycle and inspection endpoints ({@code A-02}–{@code A-06}). */
public final class HttpAdminUserManagementService implements AdminUserManagementService {
    private static final String USERS_PATH = ApiHeaders.API_V1_PREFIX + "/admin/users";
    private static final TypeReference<CursorPage<AdminLoginHistoryItemDto>> LOGIN_HISTORY_PAGE_TYPE =
            new TypeReference<>() {};
    private static final TypeReference<OffsetPage<AdminUserFriendDto>> FRIENDS_PAGE_TYPE =
            new TypeReference<>() {};

    private final RestApiClient restApiClient;

    public HttpAdminUserManagementService(RestApiClient restApiClient) {
        this.restApiClient = Objects.requireNonNull(restApiClient, "restApiClient");
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> getUserDetail(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.getAsync(USERS_PATH + "/" + userId, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<AdminCreateUserResponse> createUser(AdminCreateUserRequest request) {
        Objects.requireNonNull(request, "request");
        return restApiClient.postAsync(USERS_PATH, request, AdminCreateUserResponse.class);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> updateUser(UUID userId, AdminUpdateUserRequest request) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(request, "request");
        return restApiClient.patchAsync(USERS_PATH + "/" + userId, request, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> lockUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.postAsync(USERS_PATH + "/" + userId + "/lock", null, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> unlockUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.postAsync(USERS_PATH + "/" + userId + "/unlock", null, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> softDeleteUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.postAsync(USERS_PATH + "/" + userId + "/soft-delete", null, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> restoreUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.postAsync(USERS_PATH + "/" + userId + "/restore", null, AdminUserDetailDto.class);
    }

    @Override
    public CompletableFuture<Void> resetPassword(UUID userId, AdminResetPasswordRequest request) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(request, "request");
        return restApiClient.postEmptyAsync(USERS_PATH + "/" + userId + "/reset-password", request);
    }

    @Override
    public CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> getUserLoginHistory(
            UUID userId,
            int limit,
            String cursor
    ) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.getAsync(loginHistoryPath(userId, limit, cursor), LOGIN_HISTORY_PAGE_TYPE);
    }

    @Override
    public CompletableFuture<OffsetPage<AdminUserFriendDto>> getUserFriends(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        return restApiClient.getAsync(friendsPath(userId, page, size), FRIENDS_PAGE_TYPE);
    }

    @Override
    public boolean isLiveBackend() {
        return true;
    }

    static String loginHistoryPath(UUID userId, int limit, String cursor) {
        StringBuilder path = new StringBuilder(USERS_PATH)
                .append("/").append(userId)
                .append("/login-history?limit=").append(limit);
        if (cursor != null && !cursor.isBlank()) {
            path.append("&cursor=").append(URLEncoder.encode(cursor.strip(), StandardCharsets.UTF_8));
        }
        return path.toString();
    }

    static String friendsPath(UUID userId, int page, int size) {
        return USERS_PATH + "/" + userId + "/friends?page=" + page + "&size=" + size;
    }
}
