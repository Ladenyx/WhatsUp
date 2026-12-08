package com.chatsystem.common.dto.auth;

public record PasswordResetRequest(String username, String email) {}
