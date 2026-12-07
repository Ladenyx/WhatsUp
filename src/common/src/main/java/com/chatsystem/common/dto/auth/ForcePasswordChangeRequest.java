package com.chatsystem.common.dto.auth;

/** Request payload for {@code POST /api/v1/auth/force-password-change} (U-SCR-05). */
public record ForcePasswordChangeRequest(String newPassword) {
    @Override public String toString() { return "ForcePasswordChangeRequest[redacted]"; }
}
