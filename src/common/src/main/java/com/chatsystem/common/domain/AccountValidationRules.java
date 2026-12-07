package com.chatsystem.common.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/** Shared domain validation rules aligned with PostgreSQL CHECK constraints and DEC-07. */
public final class AccountValidationRules {
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{6,30}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@.\\s]+(\\.[^@.\\s]+)+$");
    private static final Pattern OTP_CODE_PATTERN = Pattern.compile("^[0-9]{6}$");

    private AccountValidationRules() {
    }

    public static void requireValidUsername(String username) {
        Objects.requireNonNull(username, "username");
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new IllegalArgumentException("username must match ^[A-Za-z0-9_-]{6,30}$");
        }
    }

    public static void requireValidEmail(String email, String fieldName) {
        Objects.requireNonNull(email, fieldName);
        if (!email.equals(email.trim()) || email.isEmpty() || email.length() > 254
                || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException(fieldName + " must be a trimmed valid email (<= 254 chars)");
        }
    }

    public static void requireStrongPassword(String password, String fieldName) {
        Objects.requireNonNull(password, fieldName);
        if (password.length() < 8 || password.length() > 128 || password.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must be 8-128 non-blank characters");
        }
        boolean hasUpper = password.chars().anyMatch(c -> c >= 'A' && c <= 'Z');
        boolean hasLower = password.chars().anyMatch(c -> c >= 'a' && c <= 'z');
        boolean hasDigit = password.chars().anyMatch(c -> c >= '0' && c <= '9');
        boolean hasSymbol = password.chars().anyMatch(c -> c >= '!' && c <= '~' && !Character.isLetterOrDigit(c));
        if (!hasUpper || !hasLower || !hasDigit || !hasSymbol) {
            throw new IllegalArgumentException(fieldName + " must include upper, lower, digit, and ASCII symbol");
        }
    }

    public static void requireNonEmptyPassword(String password, String fieldName) {
        Objects.requireNonNull(password, fieldName);
        if (password.isEmpty() || password.length() > 128) {
            throw new IllegalArgumentException(fieldName + " must be 1-128 characters");
        }
    }

    public static void requireValidOtpCode(String code) {
        Objects.requireNonNull(code, "code");
        if (!OTP_CODE_PATTERN.matcher(code).matches()) {
            throw new IllegalArgumentException("code must be exactly 6 ASCII digits");
        }
    }

    public static void requireValidFullName(String fullName) {
        Objects.requireNonNull(fullName, "fullName");
        String trimmed = fullName.strip();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (!fullName.equals(trimmed) || codePoints < 1 || codePoints > 100) {
            throw new IllegalArgumentException("fullName must be trimmed and 1-100 characters");
        }
    }

    public static void requireValidOptionalAddress(String address) {
        if (address == null) {
            return;
        }
        String trimmed = address.strip();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (!address.equals(trimmed) || trimmed.isEmpty() || codePoints > 255) {
            throw new IllegalArgumentException("address must be null or trimmed 1-255 characters");
        }
    }

    public static void requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName);
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}
