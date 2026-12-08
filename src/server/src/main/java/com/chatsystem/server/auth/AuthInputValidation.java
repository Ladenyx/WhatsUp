package com.chatsystem.server.auth;

import com.chatsystem.server.api.ApiException;

final class AuthInputValidation {
    private AuthInputValidation() {}

    static void field(String field, String message) {
        if (!message.isEmpty()) { throw ApiException.validation(field, "VALIDATION_FAILED", message); }
    }

    static void code(String code) {
        field("code", code != null && code.matches("[0-9]{6}") ? "" : "Nhập đủ 6 chữ số");
    }
}
