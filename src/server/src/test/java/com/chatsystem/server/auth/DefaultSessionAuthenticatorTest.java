package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.server.api.ApiException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DefaultSessionAuthenticatorTest {
    private static final Instant CREATED_AT = Instant.parse("2026-11-29T00:00:00Z");
    private static final String TOKEN = "test-token";
    private final SessionRepository repository = mock(SessionRepository.class);
    private final DefaultSessionAuthenticator authenticator = new DefaultSessionAuthenticator(repository);

    @Test
    void allowsAnUnverifiedUserClientSessionForRequestsAndWebSocketActivity() {
        AuthenticatedSession session = stubSession(UserRole.USER, AccountStatus.ACTIVE, SessionScope.USER_CLIENT, null);
        UUID device = UUID.randomUUID();

        assertThat(authenticator.authenticate(TOKEN, device)).isEqualTo(session.withDeviceId(device));
        assertThat(authenticator.isSessionStillActive(session.sessionId())).isTrue();
    }

    @ParameterizedTest
    @EnumSource(SessionScope.class)
    void stillRejectsUnverifiedAdminSessionsForBothScopes(SessionScope scope) {
        AuthenticatedSession session = stubSession(UserRole.ADMIN, AccountStatus.ACTIVE, scope, null);

        assertInactive(session, ErrorCode.EMAIL_NOT_VERIFIED);
    }

    @Test
    void rejectsAnUnverifiedUserSessionWithAdminScope() {
        AuthenticatedSession session = stubSession(UserRole.USER, AccountStatus.ACTIVE, SessionScope.ADMIN_APP, null);

        assertInactive(session, ErrorCode.EMAIL_NOT_VERIFIED);
    }

    @Test
    void revocationAndAccountLockStillPreventSessionUse() {
        AuthenticatedSession locked = stubSession(UserRole.USER, AccountStatus.LOCKED, SessionScope.USER_CLIENT, null);
        assertInactive(locked, ErrorCode.ACCOUNT_LOCKED);

        AuthenticatedSession revoked = stubSession(
                UserRole.USER, AccountStatus.ACTIVE, SessionScope.USER_CLIENT, CREATED_AT.plusSeconds(60));
        assertInactive(revoked, ErrorCode.SESSION_REVOKED);
    }

    private void assertInactive(AuthenticatedSession session, ErrorCode code) {
        ApiException exception = catchThrowableOfType(() -> authenticator.authenticate(TOKEN, null), ApiException.class);
        assertThat(exception.getErrorCode()).isEqualTo(code);
        assertThat(authenticator.isSessionStillActive(session.sessionId())).isFalse();
    }

    private AuthenticatedSession stubSession(UserRole role, AccountStatus status, SessionScope scope, Instant revokedAt) {
        AuthenticatedSession session = new AuthenticatedSession(
                UUID.randomUUID(), UUID.randomUUID(), "someone", "Test User", "test@example.test",
                role, status, false, scope, CREATED_AT, revokedAt, null);
        when(repository.findByTokenHash(SessionTokenHasher.sha256Hex(TOKEN))).thenReturn(Optional.of(session));
        when(repository.findBySessionId(session.sessionId())).thenReturn(Optional.of(session));
        return session;
    }
}
