package com.chatsystem.server.admin;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.AdminUserListItemDto;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for browsing, inspecting, and managing accounts in Admin App ({@code A-01}–{@code A-06}). */
public interface AdminUserRepository {
    OffsetPage<AdminUserListItemDto> findUsers(AdminUserQuery query);

    Optional<AdminUserDetailDto> findUserDetailById(UUID userId);

    boolean existsById(UUID userId);

    AdminUserDetailDto insertUser(
            UUID userId,
            String username,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            Gender gender,
            String passwordHash,
            Instant now
    );

    AdminUserDetailDto updateUserProfile(
            UUID userId,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            Gender gender
    );

    AdminUserDetailDto updateAccountStatus(
            UUID userId,
            AccountStatus newStatus,
            AccountStatus statusBeforeDelete,
            Instant deletedAt
    );

    boolean isSoleAdminInAnyOpenGroupWithOtherMembers(UUID userId);

    void applyAdminPasswordReset(UUID userId, String newPasswordHash, Instant issuedAt, Instant expiresAt);

    OffsetPage<AdminUserFriendDto> findDirectFriends(UUID userId, int page, int size);
}
