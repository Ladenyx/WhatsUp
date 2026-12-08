package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.desktop.client.ClientConfig;
import java.net.URI;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserAuthServiceTest {
    @Test
    void doesNotTreatUnverifiedOrTransitionResponsesAsAnApplicationSession() {
        var service = new UserAuthService(new ClientConfig(URI.create("http://127.0.0.1:9"), Duration.ofSeconds(1), Duration.ofSeconds(1), null, null));
        var session = new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT, Instant.now(),
                new AuthenticatedUserSummary(UUID.randomUUID(), "demo_user", "Test", "test@example.test", UserRole.USER, AccountStatus.ACTIVE, false));
        assertFalse(service.acceptLogin(LoginResponse.sessionGranted("test-only", session)));
        assertFalse(service.acceptLogin(LoginResponse.emailVerificationRequired("test-only", Instant.now().plusSeconds(600))));
        assertFalse(service.sessionStore().isAuthenticated());
    }
}
