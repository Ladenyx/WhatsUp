package com.chatsystem.admin.service;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Admin App boundary for inspecting and managing user profiles, lifecycle, history, and friends ({@code A-02}–{@code A-06}). */
public interface AdminUserManagementService {
    CompletableFuture<AdminUserDetailDto> getUserDetail(UUID userId);

    CompletableFuture<AdminCreateUserResponse> createUser(AdminCreateUserRequest request);

    CompletableFuture<AdminUserDetailDto> updateUser(UUID userId, AdminUpdateUserRequest request);

    CompletableFuture<AdminUserDetailDto> lockUser(UUID userId);

    CompletableFuture<AdminUserDetailDto> unlockUser(UUID userId);

    CompletableFuture<AdminUserDetailDto> softDeleteUser(UUID userId);

    CompletableFuture<AdminUserDetailDto> restoreUser(UUID userId);

    CompletableFuture<Void> resetPassword(UUID userId, AdminResetPasswordRequest request);

    CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> getUserLoginHistory(UUID userId, int limit, String cursor);

    CompletableFuture<OffsetPage<AdminUserFriendDto>> getUserFriends(UUID userId, int page, int size);

    boolean isLiveBackend();
}
