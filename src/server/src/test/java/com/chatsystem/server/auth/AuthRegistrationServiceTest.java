package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AuthRegistrationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private final RegistrationRepository repository = mock(RegistrationRepository.class);
    private final PasswordHasher hasher = new Pbkdf2PasswordHasher();
    private final EmailSender mail = mock(EmailSender.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PreSessionTokenStore tokens = new PreSessionTokenStore(clock);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private AuthRegistrationService service;
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.ok());
        service = new AuthRegistrationService(repository, hasher, mail, tx, tokens, clock);
    }

    @Test
    void createSendsOtpAndPersistsOnlyPendingCredentials() {
        var result = service.create(new CreateRegistrationRequest("demo_user", "demo@example.test", "Signup@123"));
        assertThat(result.registrationExpiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(result.codeExpiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(result.resendAvailableAt()).isEqualTo(NOW.plusSeconds(60));
        verify(repository).insertPending(eq(result.registrationId()), eq("demo_user"), eq("demo@example.test"),
                argThat(hash -> hasher.matches("Signup@123", hash)), eq(NOW), eq(NOW.plusSeconds(1800)));
        verify(repository, never()).insertVerifiedUser(any(), any(), any());
    }

    @Test
    void verifyDoesNotCreateUserAndCompletionRequiresItsToken() {
        stubPending(null, NOW.plusSeconds(1800));
        var code = new RegistrationRepository.Code(UUID.randomUUID(), hasher.hash("123456"), NOW,
                NOW.plusSeconds(600), 0, null, null);
        when(repository.latestCode(id)).thenReturn(Optional.of(code));
        VerifyRegistrationResponse verified = service.verify(id, new VerifyEmailCodeRequest("123456"));
        verify(repository).markVerified(id, code.id(), NOW);
        verify(repository, never()).insertVerifiedUser(any(), any(), any());
        stubPending(NOW, NOW.plusSeconds(1800));
        var user = new AuthenticatedUserSummary(UUID.randomUUID(), "demo_user", "Test User", "demo@example.test",
                UserRole.USER, AccountStatus.ACTIVE, true);
        when(repository.insertVerifiedUser(any(), any(), any())).thenReturn(Optional.of(user));
        var bad = new CompleteRegistrationRequest("wrong-token", "Test User", null, null, null);
        assertError(() -> service.complete(id, bad), ErrorCode.UNAUTHORIZED);
        assertThat(service.complete(id, new CompleteRegistrationRequest(verified.completionToken(),
                "Test User", null, null, null))).isEqualTo(user);
        verify(repository).markCompletedAndCancelOtherAttempts(id, "demo@example.test", NOW);
        assertError(() -> service.complete(id, new CompleteRegistrationRequest(verified.completionToken(),
                "Test User", null, null, null)), ErrorCode.UNAUTHORIZED);
    }

    @Test
    void wrongCodeRecordsAttemptWithoutIssuingCompletionRights() {
        stubPending(null, NOW.plusSeconds(1800));
        var code = new RegistrationRepository.Code(UUID.randomUUID(), hasher.hash("123456"), NOW,
                NOW.plusSeconds(600), 4, null, null);
        when(repository.latestCode(id)).thenReturn(Optional.of(code));
        assertError(() -> service.verify(id, new VerifyEmailCodeRequest("654321")), ErrorCode.VALIDATION_ERROR);
        verify(repository).failCode(code.id(), NOW);
        verify(tx).commit(any());
        verify(repository, never()).markVerified(any(), any(), any());
    }

    @Test
    void expiredCancelledOrUnverifiedRequestsCannotCreateAnAccount() {
        stubPending(null, NOW.plusSeconds(1800));
        assertError(() -> service.complete(id, new CompleteRegistrationRequest("invalid", "Test", null, null, null)),
                ErrorCode.UNAUTHORIZED);
        stubPending(null, NOW);
        assertError(() -> service.verify(id, new VerifyEmailCodeRequest("123456")), ErrorCode.RESOURCE_EXPIRED);
        verify(repository, never()).insertVerifiedUser(any(), any(), any());
    }

    @Test
    void resendHonorsCooldownAndDoesNotExtendRegistration() {
        stubPending(null, NOW.plusSeconds(300));
        when(repository.lastIssuedAt("demo@example.test")).thenReturn(Optional.of(NOW.minusSeconds(20)));
        assertError(() -> service.resend(id), ErrorCode.RATE_LIMITED);
        verify(mail, never()).sendPlainText(any(), any(), any());
        when(repository.lastIssuedAt("demo@example.test")).thenReturn(Optional.of(NOW.minusSeconds(60)));
        var result = service.resend(id);
        assertThat(result.registrationExpiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(result.codeExpiresAt()).isEqualTo(NOW.plusSeconds(300));
    }

    @Test
    void smtpFailureRollsBackPendingChangesAndDuplicateNeverSendsMail() {
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.failed("Test SMTP down"));
        var request = new CreateRegistrationRequest("demo_user", "demo@example.test", "Signup@123");
        assertError(() -> service.create(request), ErrorCode.EMAIL_DELIVERY_FAILED);
        verify(tx).rollback(any());
        reset(mail);
        when(repository.usernameExists("demo_user")).thenReturn(true);
        assertError(() -> service.create(request), ErrorCode.CONFLICT);
        verifyNoInteractions(mail);
    }

    @Test
    void weakPasswordIsReportedAsAFieldErrorByService() {
        assertThatThrownBy(() -> service.create(new CreateRegistrationRequest("demo_user", "demo@example.test", "weak")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getDetails())
                        .anySatisfy(field -> assertThat(field.field()).isEqualTo("password")));
        verifyNoInteractions(repository, mail);
    }

    @Test
    void availabilityIgnoresPendingAttemptsAndReportsInvalidFormat() {
        assertThat(service.usernameAvailability(" demo_user ").available()).isTrue();
        when(repository.usernameExists("demo_user")).thenReturn(true);
        assertThat(service.usernameAvailability("demo_user").available()).isFalse();
        assertError(() -> service.usernameAvailability("bad!"), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void changeEmailWaitsThirtySecondsAndKeepsOriginalDeadline() {
        stubPending(null, NOW.plusSeconds(300));
        when(repository.latestCode(id)).thenReturn(Optional.of(new RegistrationRepository.Code(UUID.randomUUID(), "hash",
                NOW.minusSeconds(20), NOW.plusSeconds(580), 0, null, null)));
        assertThatThrownBy(() -> service.changeEmail(id, new ChangeRegistrationEmailRequest("new@example.test")))
                .isInstanceOf(ApiException.class).satisfies(error -> {
                    assertThat(((ApiException) error).getRetryAfter()).isEqualTo(Duration.ofSeconds(10));
                });
        when(repository.latestCode(id)).thenReturn(Optional.of(new RegistrationRepository.Code(UUID.randomUUID(), "hash",
                NOW.minusSeconds(30), NOW.plusSeconds(570), 0, null, null)));
        var response = service.changeEmail(id, new ChangeRegistrationEmailRequest("new@example.test"));
        assertThat(response.registrationExpiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(response.codeExpiresAt()).isEqualTo(NOW.plusSeconds(300));
        verify(repository).updateEmail(id, "new@example.test");
        verify(repository).replaceCode(eq(id), eq("new@example.test"), anyString(), eq(NOW));
    }

    @Test
    void emailConflictHasTheFieldForTheClientAndDoesNotCancelPendingAttempts() {
        when(repository.emailExists("demo@example.test")).thenReturn(true);
        assertThatThrownBy(() -> service.create(new CreateRegistrationRequest("demo_user", "demo@example.test", "Signup@123")))
                .isInstanceOf(ApiException.class).satisfies(error -> {
                    assertThat(((ApiException) error).getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(((ApiException) error).getDetails().getFirst().field()).isEqualTo("email");
                });
        verify(repository, never()).cancel(any(), any());
    }

    private void stubPending(Instant verified, Instant expires) {
        var pending = new RegistrationRepository.Pending(id, "demo_user", "demo@example.test",
                hasher.hash("Signup@123"), NOW.minusSeconds(120), expires, verified, null, null);
        when(repository.find(id, false)).thenReturn(Optional.of(pending));
        when(repository.find(id, true)).thenReturn(Optional.of(pending));
    }

    private static void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getErrorCode()).isEqualTo(expected);
    }
}
