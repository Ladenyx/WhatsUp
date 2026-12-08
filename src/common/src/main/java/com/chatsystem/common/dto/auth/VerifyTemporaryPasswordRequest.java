package com.chatsystem.common.dto.auth;

public record VerifyTemporaryPasswordRequest(String username, String temporaryPassword) {
    @Override public String toString() { return "[redacted]"; }
}
