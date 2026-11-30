package com.chatsystem.common.dto.auth;

import com.chatsystem.common.domain.Gender;
import java.time.LocalDate;

/** Request payload for {@code POST /api/v1/auth/registrations}. */
public record RegistrationRequest(
        String username,
        String password,
        String email,
        String fullName,
        String address,
        LocalDate dateOfBirth,
        Gender gender
) {
    @Override
    public String toString() {
        return "RegistrationRequest[redacted]";
    }
}
