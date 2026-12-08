package com.chatsystem.common.dto.auth;

import com.chatsystem.common.domain.SessionScope;
import java.util.UUID;

/** Request payload for {@code POST /api/v1/auth/login}. */
public record LoginRequest(String username, String password, SessionScope scope, UUID launchId) {
    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
