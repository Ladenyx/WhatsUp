package com.chatsystem.common.dto.profile;

/** U-04 credentials; validation belongs to the server service. */
public record ChangePasswordRequest(String currentPassword, String newPassword) {
    @Override public String toString() { return "[redacted]"; }
}
