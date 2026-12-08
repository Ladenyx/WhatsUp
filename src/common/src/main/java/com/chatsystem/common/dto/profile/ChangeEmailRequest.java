package com.chatsystem.common.dto.profile;

public record ChangeEmailRequest(String newEmail, String currentPassword) {
    @Override public String toString() { return "[redacted]"; }
}
