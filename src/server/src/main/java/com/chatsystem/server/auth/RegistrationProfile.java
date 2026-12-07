package com.chatsystem.server.auth;

import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.auth.CompleteRegistrationRequest;
import com.chatsystem.server.api.ApiException;
import java.time.LocalDate;
import java.util.regex.Pattern;

/** Validated account details, without credentials. */
record RegistrationProfile(
        String username,
        String email,
        String fullName,
        String address,
        LocalDate dateOfBirth,
        Gender gender
) {
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_-]{6,30}");
    private static final Pattern EMAIL = Pattern.compile(
            "[^@\\s]+@[^@.\\s]+(?:\\.[^@.\\s]+)*", Pattern.UNICODE_CHARACTER_CLASS);

    static RegistrationProfile from(String username, String email, CompleteRegistrationRequest request, LocalDate today) {
        AuthInputValidation.field("fullName", AccountInputErrors.fullName(request.fullName()));
        AuthInputValidation.field("address", AccountInputErrors.address(request.address()));
        return new RegistrationProfile(
                username(username),
                email(email),
                fullName(request.fullName()),
                address(request.address()),
                birthDate(request.dateOfBirth(), today),
                request.gender()
        );
    }

    private static String username(String raw) {
        String value = trim(raw);
        if (value == null || !USERNAME.matcher(value).matches()) {
            throw invalid("username", "Tên đăng nhập phải có 6–30 ký tự chữ, số, dấu _ hoặc dấu -.");
        }
        return value;
    }

    private static String email(String raw) {
        String value = trim(raw);
        if (value == null || !withinLength(value, 254) || !EMAIL.matcher(value).matches()) {
            throw invalid("email", "Địa chỉ email không hợp lệ.");
        }
        return value;
    }

    private static String fullName(String raw) {
        String value = trim(raw);
        if (value == null || !withinLength(value, 100)) {
            throw invalid("fullName", "Họ tên là bắt buộc và không được vượt quá 100 ký tự.");
        }
        return value;
    }

    private static String address(String raw) {
        String value = trim(raw);
        if (value != null && !withinLength(value, 255)) {
            throw invalid("address", "Địa chỉ không hợp lệ hoặc vượt quá 255 ký tự.");
        }
        return value;
    }

    private static LocalDate birthDate(LocalDate value, LocalDate today) {
        if (value != null && (value.getYear() < 1 || value.isAfter(today))) {
            throw invalid("dateOfBirth", value.getYear() < 1 ? "Ngày sinh không hợp lệ." : "Ngày sinh không được ở tương lai.");
        }
        return value;
    }

    private static boolean withinLength(String value, int maximum) {
        return value.indexOf('\0') < 0 && value.codePointCount(0, value.length()) <= maximum;
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ApiException invalid(String field, String message) {
        return ApiException.validation(field, "VALIDATION_FAILED", message);
    }
}
