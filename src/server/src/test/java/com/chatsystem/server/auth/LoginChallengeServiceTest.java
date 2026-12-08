package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class LoginChallengeServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final LoginChallengeRepository repository = mock(LoginChallengeRepository.class);
    private final RegistrationRepository registrations = mock(RegistrationRepository.class);
    private final PasswordHasher hasher = new Pbkdf2PasswordHasher();
    private final EmailSender mail = mock(EmailSender.class);
    private final PreSessionTokenStore tokens = new PreSessionTokenStore(clock);
    private final SessionRevocationService revocations = mock(SessionRevocationService.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final UUID userId = UUID.randomUUID(), temporaryId = UUID.randomUUID();
    private LoginChallengeService service;

    @BeforeEach void setup() {
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.ok());
        service = new LoginChallengeService(repository, registrations, hasher, mail, tokens, tx, clock, revocations);
        when(repository.account(userId)).thenReturn(Optional.of(account(AccountStatus.ACTIVE)));
        when(repository.temporaryUser(temporaryId)).thenReturn(Optional.of(userId));
        when(repository.liveTemporary(temporaryId, userId)).thenReturn(Optional.of(
                new LoginChallengeRepository.Temporary(temporaryId, "hash", NOW.plusSeconds(300), null, null)));
    }

    @Test void forceChangeValidatesStrengthConsumesTemporaryAndRevokesBothScopes() {
        String token = tokens.issue(PreSessionTokenStore.Purpose.FORCE_PASSWORD_CHANGE, temporaryId, "demo@example.test", NOW.plusSeconds(300));
        assertThatThrownBy(() -> service.forcePasswordChange(token, new ForcePasswordChangeRequest("weak")))
                .isInstanceOf(ApiException.class).satisfies(error -> assertThat(((ApiException) error).getDetails().getFirst().field()).isEqualTo("newPassword"));
        verify(repository, never()).completePasswordChange(any(), any(), any(), any());
        service.forcePasswordChange(token, new ForcePasswordChangeRequest("Strong@123"));
        verify(repository).completePasswordChange(eq(userId), eq(temporaryId), argThat(hash -> hasher.matches("Strong@123", hash)), eq(NOW));
        verify(revocations).revokeAllForUser(userId, SessionRevocationReason.PASSWORD_CHANGED, "Mật khẩu đã được thay đổi. Vui lòng đăng nhập lại.", null);
        assertThatThrownBy(() -> service.forcePasswordChange(token, new ForcePasswordChangeRequest("Strong@456"))).isInstanceOf(ApiException.class);
    }

    @Test void lockedAccountOrExpiredTemporaryCannotChangePasswordOrRevokeSessions() {
        String token = tokens.issue(PreSessionTokenStore.Purpose.FORCE_PASSWORD_CHANGE, temporaryId, "demo@example.test", NOW.plusSeconds(300));
        when(repository.account(userId)).thenReturn(Optional.of(account(AccountStatus.LOCKED)));
        assertThatThrownBy(() -> service.forcePasswordChange(token, new ForcePasswordChangeRequest("Strong@123"))).isInstanceOf(ApiException.class);
        when(repository.account(userId)).thenReturn(Optional.of(account(AccountStatus.ACTIVE)));
        when(repository.liveTemporary(temporaryId, userId)).thenReturn(Optional.of(new LoginChallengeRepository.Temporary(temporaryId, "hash", NOW, null, null)));
        assertThatThrownBy(() -> service.forcePasswordChange(token, new ForcePasswordChangeRequest("Strong@123"))).isInstanceOf(ApiException.class);
        verify(repository, never()).completePasswordChange(any(), any(), any(), any());
        verifyNoInteractions(revocations);
    }

    @Test void emailLoginAndResendProvideMaskAndServerCooldownWithoutExtendingGrant() {
        var login = service.emailRequired(account(AccountStatus.ACTIVE));
        assertThat(login.maskedEmail()).isEqualTo("d***@example.test");
        assertThat(login.resendAvailableAt()).isEqualTo(NOW.plusSeconds(60));
        when(repository.emailCode(userId, "demo@example.test")).thenReturn(Optional.of(new RegistrationRepository.Code(
                UUID.randomUUID(), "hash", NOW.minusSeconds(20), NOW.plusSeconds(580), 0, null, null)));
        assertThatThrownBy(() -> service.resendEmail(login.transitionToken())).isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getRetryAfter()).isEqualTo(Duration.ofSeconds(40)));
        when(repository.emailCode(userId, "demo@example.test")).thenReturn(Optional.of(new RegistrationRepository.Code(
                UUID.randomUUID(), "hash", NOW.minusSeconds(60), NOW.plusSeconds(540), 0, null, null)));
        var resent = service.resendEmail(login.transitionToken());
        assertThat(resent.transitionToken()).isEqualTo(login.transitionToken());
        assertThat(resent.transitionExpiresAt()).isEqualTo(login.transitionExpiresAt());
        verify(repository, times(2)).issueEmailCode(eq(userId), eq("demo@example.test"), anyString(), eq(NOW));
    }

    @Test void neverHashesCompletedOrRevokedTemporaryHistory() {
        var passwordHasher = mock(PasswordHasher.class);
        var isolated = new LoginChallengeService(repository, registrations, passwordHasher, mail, tokens, tx, clock, revocations);
        when(repository.temporaryCredentials(userId)).thenReturn(List.of(
                new LoginChallengeRepository.Temporary(temporaryId, "used", NOW.plusSeconds(300), NOW.minusSeconds(10), null),
                new LoginChallengeRepository.Temporary(UUID.randomUUID(), "revoked", NOW.plusSeconds(300), null, NOW.minusSeconds(10))));
        assertThat(isolated.findTemporary(userId, "Temporary@123")).isEmpty();
        verifyNoInteractions(passwordHasher);
    }

    private AuthAccountRecord account(AccountStatus status) {
        return new AuthAccountRecord(userId, "demo_user", "Demo", "demo@example.test", UserRole.USER, status, "hash", false);
    }
}
