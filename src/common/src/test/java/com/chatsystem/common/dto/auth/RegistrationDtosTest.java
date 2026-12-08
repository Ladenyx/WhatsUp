package com.chatsystem.common.dto.auth;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistrationDtosTest {
    @Test
    void secretsAreNotIncludedInDiagnosticStrings() {
        assertFalse(new CreateRegistrationRequest("demo_user", "demo@example.test", "Secret@123").toString()
                .contains("Secret@123"));
        assertFalse(new VerifyEmailCodeRequest("123456").toString().contains("123456"));
        assertFalse(new CompleteRegistrationRequest("completion-secret", "Test User", null, null, null).toString()
                .contains("completion-secret"));
        assertFalse(new VerifyRegistrationResponse(UUID.randomUUID(), "completion-secret", Instant.now()).toString()
                .contains("completion-secret"));
    }

    @Test
    void loginCredentialsAndTransitionTokensAreRedacted() {
        assertFalse(new LoginRequest("demo_user", "private-password", com.chatsystem.common.domain.SessionScope.USER_CLIENT,
                UUID.randomUUID()).toString().contains("private-password"));
        assertFalse(LoginResponse.emailVerificationRequired("private-transition", Instant.now().plusSeconds(600))
                .toString().contains("private-transition"));
    }

    @Test
    void requestDtosCarryInvalidInputToServiceForFieldLevelValidation() {
        assertDoesNotThrow(() -> new VerifyEmailCodeRequest("１２３４５６"));
        assertDoesNotThrow(() -> new CreateRegistrationRequest(null, "bad", "weak"));
        assertDoesNotThrow(() -> new CompleteRegistrationRequest(null, "", null, null, null));
        assertFalse(new ForcePasswordChangeRequest("Secret@123").toString().contains("Secret@123"));
    }
}
