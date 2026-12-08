package com.chatsystem.common.dto.auth;

/** Request payload for {@code POST /api/v1/auth/registrations} (U-01, U-SCR-02). */
public record CreateRegistrationRequest(String username, String email, String password) {
    @Override
    public String toString() {
        return "CreateRegistrationRequest[redacted]";
    }
}
