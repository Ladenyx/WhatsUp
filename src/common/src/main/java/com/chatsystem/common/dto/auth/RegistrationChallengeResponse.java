package com.chatsystem.common.dto.auth;

import com.chatsystem.common.domain.AccountValidationRules;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Response payload for {@code POST /api/v1/auth/registrations} and {@code .../resend-code}. */
public record RegistrationChallengeResponse(
        UUID registrationId,
        String maskedEmail,
        Instant registrationExpiresAt,
        Instant codeExpiresAt,
        Instant resendAvailableAt
) {
    public RegistrationChallengeResponse {
        Objects.requireNonNull(registrationId, "registrationId");
        AccountValidationRules.requireNonBlank(maskedEmail, "maskedEmail");
        Objects.requireNonNull(registrationExpiresAt, "registrationExpiresAt");
        Objects.requireNonNull(codeExpiresAt, "codeExpiresAt");
        Objects.requireNonNull(resendAvailableAt, "resendAvailableAt");
        if (codeExpiresAt.isAfter(registrationExpiresAt)) {
            throw new IllegalArgumentException("codeExpiresAt must not exceed registrationExpiresAt");
        }
    }
}
