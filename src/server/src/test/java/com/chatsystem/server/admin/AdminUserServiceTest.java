package com.chatsystem.server.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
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
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.Pbkdf2PasswordHasher;
import com.chatsystem.server.auth.SessionRevocationService;
import com.chatsystem.server.mail.EmailDeliveryResult;
import com.chatsystem.server.mail.EmailSender;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AdminUserServiceTest {
    private static final Instant FIXED_NOW = Instant.parse("2026-11-28T10:00:00Z");

    private AdminUserRepository userRepository;
    private AdminLoginLogRepository loginLogRepository;
    private Pbkdf2PasswordHasher passwordHasher;
    private SessionRevocationService revocationService;
    private EmailSender emailSender;
    private AdminUserService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(AdminUserRepository.class);
        loginLogRepository = mock(AdminLoginLogRepository.class);
        passwordHasher = new Pbkdf2PasswordHasher();
        revocationService = mock(SessionRevocationService.class);
        emailSender = mock(EmailSender.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new AdminUserService(
                userRepository,
                loginLogRepository,
                passwordHasher,
                revocationService,
                emailSender,
                txManager,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createUserPreservesAccountEvenWhenSmtpFails() {
        AdminUserDetailDto createdDetail = userDetail(UUID.randomUUID(), UserRole.USER, AccountStatus.ACTIVE, null, null);
        when(userRepository.insertUser(any(), eq("minhan_01"), eq("Nguyễn Minh An"),
                eq("minhan@whatsup.local"), eq("TP.HCM"), eq(LocalDate.of(2002, 5, 10)),
                eq(Gender.MALE), any(), eq(FIXED_NOW)))
                .thenReturn(createdDetail);
        when(emailSender.sendPlainText(eq("minhan@whatsup.local"), any(), any()))
                .thenReturn(EmailDeliveryResult.failed("SMTP not configured"));

        AdminCreateUserResponse res = service.createUser(new AdminCreateUserRequest(
                " minhan_01 ", " Nguyễn Minh An ", " minhan@whatsup.local ", " TP.HCM ",
                LocalDate.of(2002, 5, 10), Gender.MALE
        ));

        assertThat(res.user()).isEqualTo(createdDetail);
        assertThat(res.activationEmailSent()).isFalse();
        assertThat(res.emailDeliveryError()).contains("SMTP");
    }

    @Test
    void createUserRejectsInvalidUsernameAndFutureDob() {
        assertThatThrownBy(() -> service.createUser(new AdminCreateUserRequest(
                "short", "Nguyễn Minh An", "a@b.local", null, null, null
        )))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> service.createUser(new AdminCreateUserRequest(
                "valid_01", "Nguyễn Minh An", "a@b.local", null, LocalDate.of(2027, 1, 1), null
        )))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void lockAndSoftDeleteRevokeSessionsAndProtectAdminOrLastGroupAdmin() {
        UUID userId = UUID.randomUUID();
        AdminUserDetailDto active = userDetail(userId, UserRole.USER, AccountStatus.ACTIVE, null, null);
        AdminUserDetailDto locked = userDetail(userId, UserRole.USER, AccountStatus.LOCKED, null, null);
        when(userRepository.findUserDetailById(userId)).thenReturn(Optional.of(active));
        when(userRepository.updateAccountStatus(userId, AccountStatus.LOCKED, null, null)).thenReturn(locked);

        assertThat(service.lockUser(userId).status()).isEqualTo(AccountStatus.LOCKED);
        verify(revocationService).revokeAllForUser(
                eq(userId), eq(SessionRevocationReason.ACCOUNT_LOCKED), any(), isNull());

        when(userRepository.isSoleAdminInAnyOpenGroupWithOtherMembers(userId)).thenReturn(true);
        assertThatThrownBy(() -> service.softDeleteUser(userId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.LAST_GROUP_ADMIN_REQUIRED);

        when(userRepository.isSoleAdminInAnyOpenGroupWithOtherMembers(userId)).thenReturn(false);
        AdminUserDetailDto deleted = userDetail(
                userId, UserRole.USER, AccountStatus.DELETED, AccountStatus.ACTIVE, FIXED_NOW);
        when(userRepository.updateAccountStatus(userId, AccountStatus.DELETED, AccountStatus.ACTIVE, FIXED_NOW))
                .thenReturn(deleted);

        assertThat(service.softDeleteUser(userId).status()).isEqualTo(AccountStatus.DELETED);
        verify(revocationService).revokeAllForUser(
                eq(userId), eq(SessionRevocationReason.ACCOUNT_DELETED), any(), isNull());

        UUID adminId = UUID.randomUUID();
        when(userRepository.findUserDetailById(adminId))
                .thenReturn(Optional.of(userDetail(adminId, UserRole.ADMIN, AccountStatus.ACTIVE, null, null)));
        assertThatThrownBy(() -> service.lockUser(adminId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void restoreEnforcesDeadlineAndEditRejectsDeletedUser() {
        UUID userId = UUID.randomUUID();
        Instant expiredDeletedAt = FIXED_NOW.minus(Duration.ofDays(31));
        AdminUserDetailDto expired = userDetail(
                userId, UserRole.USER, AccountStatus.DELETED, AccountStatus.LOCKED, expiredDeletedAt);
        when(userRepository.findUserDetailById(userId)).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.restoreUser(userId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.RESOURCE_EXPIRED);

        assertThatThrownBy(() -> service.updateUser(userId, new AdminUpdateUserRequest(
                "Họ tên mới", "new@whatsup.local", null, null, null
        )))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        AdminUserDetailDto recent = userDetail(
                userId, UserRole.USER, AccountStatus.DELETED, AccountStatus.LOCKED, FIXED_NOW.minus(Duration.ofDays(5)));
        AdminUserDetailDto restored = userDetail(userId, UserRole.USER, AccountStatus.LOCKED, null, null);
        when(userRepository.findUserDetailById(userId)).thenReturn(Optional.of(recent));
        when(userRepository.updateAccountStatus(userId, AccountStatus.LOCKED, null, null)).thenReturn(restored);

        assertThat(service.restoreUser(userId).status()).isEqualTo(AccountStatus.LOCKED);
    }

    @Test
    void resetPasswordChecksExpectedEmailAndSmtpBeforeUpdatingDatabase() {
        UUID userId = UUID.randomUUID();
        AdminUserDetailDto active = userDetail(userId, UserRole.USER, AccountStatus.ACTIVE, null, null);
        when(userRepository.findUserDetailById(userId)).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> service.resetPassword(userId, new AdminResetPasswordRequest("other@whatsup.local")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        when(emailSender.sendPlainText(eq("minhan@whatsup.local"), any(), any()))
                .thenReturn(EmailDeliveryResult.failed("SMTP down"));
        assertThatThrownBy(() -> service.resetPassword(userId, new AdminResetPasswordRequest("minhan@whatsup.local")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EMAIL_DELIVERY_FAILED);
        verify(userRepository, never()).applyAdminPasswordReset(any(), any(), any(), any());

        when(emailSender.sendPlainText(eq("minhan@whatsup.local"), any(), any()))
                .thenReturn(EmailDeliveryResult.ok());
        service.resetPassword(userId, new AdminResetPasswordRequest("minhan@whatsup.local"));
        verify(userRepository).applyAdminPasswordReset(
                eq(userId), any(), eq(FIXED_NOW), eq(FIXED_NOW.plus(Duration.ofMinutes(15))));
        verify(revocationService).revokeAllForUser(
                eq(userId), eq(SessionRevocationReason.PASSWORD_CHANGED), any(), isNull());
    }

    @Test
    void loginCursorRoundTripsNanosecondsAndRejectsInvalidCursor() {
        UUID eventId = UUID.randomUUID();
        Instant ts = Instant.parse("2026-11-28T09:15:30.123456Z");
        String encoded = new LoginLogCursor(ts, eventId).encode();
        LoginLogCursor decoded = LoginLogCursor.decode(encoded);
        assertThat(decoded).isEqualTo(new LoginLogCursor(ts, eventId));

        assertThatThrownBy(() -> service.listGlobalLoginLogs(25, "not-valid-base64"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CURSOR);

        CursorPage<AdminLoginHistoryItemDto> expected = new CursorPage<>(
                List.of(new AdminLoginHistoryItemDto(eventId, null, null, null, ts, SessionScope.USER_CLIENT)),
                null,
                false
        );
        when(loginLogRepository.findAll(25, decoded)).thenReturn(expected);
        assertThat(service.listGlobalLoginLogs(25, encoded)).isEqualTo(expected);
    }

    private static AdminUserDetailDto userDetail(
            UUID id,
            UserRole role,
            AccountStatus status,
            AccountStatus statusBeforeDelete,
            Instant deletedAt
    ) {
        return new AdminUserDetailDto(
                id,
                role == UserRole.ADMIN ? "sysadmin" : "minhan_01",
                "Nguyễn Minh An",
                "minhan@whatsup.local",
                "TP.HCM",
                LocalDate.of(2002, 5, 10),
                Gender.MALE,
                role,
                status,
                statusBeforeDelete,
                true,
                Instant.parse("2026-10-01T00:00:00Z"),
                deletedAt,
                deletedAt == null ? null : deletedAt.plus(Duration.ofDays(30)),
                2
        );
    }
}
