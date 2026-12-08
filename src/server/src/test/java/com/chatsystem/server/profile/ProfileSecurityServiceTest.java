package com.chatsystem.server.profile;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.profile.ChangePasswordRequest;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

class ProfileSecurityServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-08T08:00:00Z");
    private final UUID userId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final UUID otherId = UUID.randomUUID();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ProfileSecurityRepository accounts = mock(ProfileSecurityRepository.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final SessionRevocationPublisher publisher = mock(SessionRevocationPublisher.class);
    private final TestTransactions transactions = new TestTransactions();
    private ProfileSecurityService service;

    @BeforeEach void setup() {
        service = new ProfileSecurityService(accounts, hasher, sessions,
                new SessionRevocationService(sessions, publisher, clock), transactions, clock);
        when(accounts.lockedAccount(userId)).thenReturn(Optional.of(account(AccountStatus.ACTIVE, true)));
        when(sessions.findBySessionId(sessionId)).thenReturn(Optional.of(session(SessionScope.USER_CLIENT, null)));
        when(hasher.matches("Current@123", "old-hash")).thenReturn(true);
        when(hasher.hash("Changed@123")).thenReturn("new-hash");
        when(sessions.revokeAllUserSessions(userId, NOW, sessionId)).thenReturn(List.of(otherId));
    }

    @Test void changesPasswordAndRevokesOtherScopesOnlyAfterCommit() {
        doAnswer(call -> {
            assertThat(transactions.committed).isTrue();
            return null;
        }).when(publisher).publishSessionRevoked(eq(otherId), any(), anyString());
        service.changePassword(session(SessionScope.USER_CLIENT, null), new ChangePasswordRequest("Current@123", "Changed@123"));
        verify(accounts).updatePassword(userId, "new-hash", NOW);
        verify(sessions).revokeAllUserSessions(userId, NOW, sessionId);
        verify(publisher).publishSessionRevoked(eq(otherId), eq(SessionRevocationReason.PASSWORD_CHANGED), anyString());
        verify(sessions, never()).revokeSession(eq(sessionId), any());
    }

    @Test void wrongCurrentPasswordIsFieldValidationNotSessionExpiry() {
        ApiException failure = catchThrowableOfType(() -> service.changePassword(session(SessionScope.USER_CLIENT, null),
                new ChangePasswordRequest("Wrong@123", "Changed@123")), ApiException.class);
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(failure.getDetails()).anySatisfy(error -> {
            assertThat(error.field()).isEqualTo("currentPassword");
            assertThat(error.message()).isEqualTo("Mật khẩu hiện tại không đúng.");
        });
        verify(accounts, never()).updatePassword(any(), any(), any());
        verifyNoInteractions(publisher);
    }

    @Test void rejectsMissingCurrentAndAllWeakPasswordVariants() {
        for (String current : Arrays.asList(null, "", "   ")) {
            assertValidation(new ChangePasswordRequest(current, "Changed@123"), "currentPassword");
        }
        for (String password : Arrays.asList(null, "", "short", "lowercase1!", "UPPERCASE1!", "NoDigits!!", "NoSymbols123", "A1!" + "a".repeat(126))) {
            assertValidation(new ChangePasswordRequest("Current@123", password), "newPassword");
        }
        verify(accounts, never()).updatePassword(any(), any(), any());
    }

    @Test void rechecksSessionAndAccountUnderLock() {
        when(sessions.findBySessionId(sessionId)).thenReturn(Optional.of(session(SessionScope.USER_CLIENT, NOW)));
        assertThatThrownBy(() -> service.changePassword(session(SessionScope.USER_CLIENT, null),
                new ChangePasswordRequest("Current@123", "Changed@123")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        when(sessions.findBySessionId(sessionId)).thenReturn(Optional.of(session(SessionScope.USER_CLIENT, null)));
        when(accounts.lockedAccount(userId)).thenReturn(Optional.of(account(AccountStatus.LOCKED, true)));
        assertThatThrownBy(() -> service.changePassword(session(SessionScope.USER_CLIENT, null),
                new ChangePasswordRequest("Current@123", "Changed@123"))).isInstanceOf(ApiException.class);
        verify(accounts, never()).updatePassword(any(), any(), any());
    }

    @Test void rolledBackPasswordUpdatePublishesNothing() {
        transactions.failCommit = true;
        assertThatThrownBy(() -> service.changePassword(session(SessionScope.USER_CLIENT, null),
                new ChangePasswordRequest("Current@123", "Changed@123"))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(publisher);
    }

    @Test void secretsAreRedactedAndInvalidDtosCanReachServiceValidation() {
        assertThat(new ChangePasswordRequest("Secret@123", "Next@123").toString()).doesNotContain("Secret", "Next");
        assertThatCode(() -> new ChangePasswordRequest(null, null)).doesNotThrowAnyException();
    }

    private void assertValidation(ChangePasswordRequest request, String field) {
        assertThatThrownBy(() -> service.changePassword(session(SessionScope.USER_CLIENT, null), request))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(failure.getDetails()).anySatisfy(error -> assertThat(error.field()).isEqualTo(field));
                });
    }
    private AuthAccountRecord account(AccountStatus status, boolean verified) {
        return new AuthAccountRecord(userId, "alice01", "Alice", "alice@example.test", UserRole.USER, status, "old-hash", verified);
    }
    private AuthenticatedSession session(SessionScope scope, Instant revoked) {
        return new AuthenticatedSession(sessionId, userId, "alice01", "Alice", "alice@example.test", UserRole.USER,
                AccountStatus.ACTIVE, true, scope, NOW.minusSeconds(10), revoked, null);
    }
    private static final class TestTransactions extends AbstractPlatformTransactionManager {
        boolean committed;
        boolean failCommit;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) {
            if (failCommit) throw new IllegalStateException("commit failed");
            committed = true;
        }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
