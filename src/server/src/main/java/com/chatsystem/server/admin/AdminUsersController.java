package com.chatsystem.server.admin;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.AdminUserListItemDto;
import com.chatsystem.server.api.ApiException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Exposes user directory, profile lifecycle, login history, and friend queries for Admin App ({@code A-01}–{@code A-06}). */
@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/admin/users")
public class AdminUsersController {
    private final AdminUserRepository adminUserRepository;
    private final AdminUserService adminUserService;

    public AdminUsersController(AdminUserRepository adminUserRepository, AdminUserService adminUserService) {
        this.adminUserRepository = Objects.requireNonNull(adminUserRepository, "adminUserRepository");
        this.adminUserService = Objects.requireNonNull(adminUserService, "adminUserService");
    }

    @GetMapping
    public OffsetPage<AdminUserListItemDto> listUsers(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String status,
            @RequestParam(required = false, defaultValue = "fullName") String sortBy,
            @RequestParam(required = false, defaultValue = "ASC") String sortDir,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "25") int size
    ) {
        AdminUserQuery query = new AdminUserQuery(
                name,
                username,
                parseStatus(status),
                AdminUserSortField.parse(sortBy),
                parseSortDirection(sortDir),
                page,
                size
        );
        return adminUserRepository.findUsers(query);
    }

    @GetMapping("/{userId}")
    public AdminUserDetailDto getUserDetail(@PathVariable UUID userId) {
        return adminUserService.getUserDetail(userId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminCreateUserResponse createUser(@RequestBody AdminCreateUserRequest request) {
        return adminUserService.createUser(request);
    }

    @PatchMapping("/{userId}")
    public AdminUserDetailDto updateUser(
            @PathVariable UUID userId,
            @RequestBody AdminUpdateUserRequest request
    ) {
        return adminUserService.updateUser(userId, request);
    }

    @PostMapping("/{userId}/lock")
    public AdminUserDetailDto lockUser(@PathVariable UUID userId) {
        return adminUserService.lockUser(userId);
    }

    @PostMapping("/{userId}/unlock")
    public AdminUserDetailDto unlockUser(@PathVariable UUID userId) {
        return adminUserService.unlockUser(userId);
    }

    @PostMapping("/{userId}/soft-delete")
    public AdminUserDetailDto softDeleteUser(@PathVariable UUID userId) {
        return adminUserService.softDeleteUser(userId);
    }

    @PostMapping("/{userId}/restore")
    public AdminUserDetailDto restoreUser(@PathVariable UUID userId) {
        return adminUserService.restoreUser(userId);
    }

    @PostMapping("/{userId}/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(
            @PathVariable UUID userId,
            @RequestBody AdminResetPasswordRequest request
    ) {
        adminUserService.resetPassword(userId, request);
    }

    @GetMapping("/{userId}/login-history")
    public CursorPage<AdminLoginHistoryItemDto> getLoginHistory(
            @PathVariable UUID userId,
            @RequestParam(required = false, defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor
    ) {
        return adminUserService.getUserLoginHistory(userId, limit, cursor);
    }

    @GetMapping("/{userId}/friends")
    public OffsetPage<AdminUserFriendDto> getFriends(
            @PathVariable UUID userId,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "50") int size
    ) {
        return adminUserService.getUserFriends(userId, page, size);
    }

    private static AccountStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AccountStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạng thái tài khoản không hợp lệ: " + raw);
        }
    }

    private static SortDirection parseSortDirection(String raw) {
        if (raw == null || raw.isBlank()) {
            return SortDirection.ASC;
        }
        try {
            return SortDirection.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Hướng sắp xếp không hợp lệ: " + raw);
        }
    }
}
