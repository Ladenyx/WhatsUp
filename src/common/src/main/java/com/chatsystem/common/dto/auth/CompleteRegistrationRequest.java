package com.chatsystem.common.dto.auth;

import com.chatsystem.common.domain.Gender;
import java.time.LocalDate;

/** Request payload for {@code POST /api/v1/auth/registrations/{registrationId}/complete} (U-01 Step 4). */
public record CompleteRegistrationRequest(
        String completionToken,
        String fullName,
        String address,
        LocalDate dateOfBirth,
        Gender gender
) {
    @Override
    public String toString() {
        return "CompleteRegistrationRequest[redacted]";
    }
}
