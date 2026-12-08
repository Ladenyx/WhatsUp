package com.chatsystem.common.dto.auth;

/** Request payload containing a 6-digit email verification code (U-SCR-03, U-DLG-01). */
public record VerifyEmailCodeRequest(String code) {
    @Override
    public String toString() {
        return "VerifyEmailCodeRequest[redacted]";
    }
}
