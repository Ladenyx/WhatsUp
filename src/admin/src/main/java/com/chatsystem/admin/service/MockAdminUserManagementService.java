package com.chatsystem.admin.service;

import com.chatsystem.admin.mock.UserManagementFixtures;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.desktop.mock.model.MockLoginLog;
import com.chatsystem.desktop.mock.model.MockUser;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Deterministic offline mock implementation backed by {@link UserManagementFixtures}. */
public final class MockAdminUserManagementService implements AdminUserManagementService {
    private static final Duration SOFT_DELETE_RETENTION = Duration.ofDays(30);

    @Override
    public CompletableFuture<AdminUserDetailDto> getUserDetail(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        MockUser user = findByUuid(userId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown mock user UUID: " + userId));
        return CompletableFuture.completedFuture(toDetail(user));
    }

    @Override
    public CompletableFuture<AdminCreateUserResponse> createUser(AdminCreateUserRequest request) {
        throw new UnsupportedOperationException("Mock mode closes the dialog synchronously.");
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> updateUser(UUID userId, AdminUpdateUserRequest request) {
        throw new UnsupportedOperationException("Mock mode closes the dialog synchronously.");
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> lockUser(UUID userId) {
        return getUserDetail(userId);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> unlockUser(UUID userId) {
        return getUserDetail(userId);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> softDeleteUser(UUID userId) {
        return getUserDetail(userId);
    }

    @Override
    public CompletableFuture<AdminUserDetailDto> restoreUser(UUID userId) {
        return getUserDetail(userId);
    }

    @Override
    public CompletableFuture<Void> resetPassword(UUID userId, AdminResetPasswordRequest request) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> getUserLoginHistory(
            UUID userId,
            int limit,
            String cursor
    ) {
        Objects.requireNonNull(userId, "userId");
        MockUser user = findByUuid(userId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown mock user UUID: " + userId));
        List<AdminLoginHistoryItemDto> items = UserManagementFixtures.loginHistory(user.id()).stream()
                .map(log -> toLoginHistoryDto(log, user))
                .toList();
        return CompletableFuture.completedFuture(new CursorPage<>(items, null, false));
    }

    @Override
    public CompletableFuture<OffsetPage<AdminUserFriendDto>> getUserFriends(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        MockUser user = findByUuid(userId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown mock user UUID: " + userId));
        List<AdminUserFriendDto> all = UserManagementFixtures.friends(user.id()).stream()
                .map(friend -> new AdminUserFriendDto(
                        MockAdminUserDirectoryService.idForMockUser(friend.id()),
                        friend.username(),
                        friend.fullName(),
                        AccountStatus.valueOf(friend.status().name()),
                        friend.createdAt()
                ))
                .toList();
        int from = Math.min(page * size, all.size());
        int to = Math.min(from + size, all.size());
        return CompletableFuture.completedFuture(OffsetPage.of(all.subList(from, to), page, size, all.size()));
    }

    @Override
    public boolean isLiveBackend() {
        return false;
    }

    static AdminLoginHistoryItemDto toLoginHistoryDto(MockLoginLog log, MockUser user) {
        UUID logId = UUID.nameUUIDFromBytes((log.userId() + "|" + log.loggedInAt()).getBytes(StandardCharsets.UTF_8));
        SessionScope scope = log.scope() == MockLoginLog.Scope.USER_CLIENT
                ? SessionScope.USER_CLIENT
                : SessionScope.ADMIN_APP;
        return new AdminLoginHistoryItemDto(
                logId,
                user == null ? null : MockAdminUserDirectoryService.idForMockUser(user.id()),
                user == null ? null : user.username(),
                user == null ? null : user.fullName(),
                log.loggedInAt(),
                scope
        );
    }

    private static Optional<MockUser> findByUuid(UUID userId) {
        return UserManagementFixtures.users().stream()
                .filter(user -> MockAdminUserDirectoryService.idForMockUser(user.id()).equals(userId))
                .findFirst();
    }

    private static AdminUserDetailDto toDetail(MockUser user) {
        AccountStatus status = AccountStatus.valueOf(user.status().name());
        Instant deletedAt = user.deletedAt().orElse(null);
        Instant restoreDeadlineAt = deletedAt == null ? null : deletedAt.plus(SOFT_DELETE_RETENTION);
        AccountStatus statusBeforeDelete = status == AccountStatus.DELETED ? AccountStatus.ACTIVE : null;
        Gender gender = switch (user.gender()) {
            case MALE -> Gender.MALE;
            case FEMALE -> Gender.FEMALE;
            case UNSPECIFIED -> null;
        };
        int friendCount = UserManagementFixtures.friends(user.id()).size();
        return new AdminUserDetailDto(
                MockAdminUserDirectoryService.idForMockUser(user.id()),
                user.username(),
                user.fullName(),
                user.email(),
                user.address(),
                user.birthDate().orElse(null),
                gender,
                user.role() == MockUser.Role.ADMIN ? UserRole.ADMIN : UserRole.USER,
                status,
                statusBeforeDelete,
                true,
                user.createdAt(),
                deletedAt,
                restoreDeadlineAt,
                friendCount
        );
    }
}
