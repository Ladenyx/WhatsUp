package com.chatsystem.common.dto.auth;

import com.chatsystem.common.domain.AccountValidationRules;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Response payload for {@code POST /api/v1/auth/registrations/{registrationId}/verify}. */
public record VerifyRegistrationResponse(
        UUID registrationId,
        String completionToken,
        Instant registrationExpiresAt
) {
    public VerifyRegistrationResponse {
        Objects.requireNonNull(registrationId, "registrationId");
        AccountValidationRules.requireNonBlank(completionToken, "completionToken");
        Objects.requireNonNull(registrationExpiresAt, "registrationExpiresAt");
    }
    @Override
    public String toString() {
        return "VerifyRegistrationResponse[redacted]";
    }
}
