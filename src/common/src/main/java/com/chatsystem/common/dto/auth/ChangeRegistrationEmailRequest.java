package com.chatsystem.common.dto.auth;

public record ChangeRegistrationEmailRequest(String email) {
    @Override public String toString() { return "ChangeRegistrationEmailRequest[redacted]"; }
}
