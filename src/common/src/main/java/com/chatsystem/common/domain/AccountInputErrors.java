package com.chatsystem.common.domain;

/** DEC-07 field feedback shared by the desktop forms and server validation. Empty means valid. */
public final class AccountInputErrors {
    private AccountInputErrors() {}

    public static String username(String raw) {
        String value = trim(raw);
        if (value.isEmpty()) { return "Vui lòng nhập tên đăng nhập."; }
        if (value.length() < 6 || value.length() > 30) { return "Tên đăng nhập phải có từ 6 đến 30 ký tự."; }
        return value.matches("[A-Za-z0-9_-]+") ? "" : "Chỉ dùng chữ cái không dấu, chữ số, dấu _ và dấu -.";
    }

    public static String password(String value) {
        if (value == null || value.isEmpty()) { return "Vui lòng nhập mật khẩu."; }
        if (value.length() < 8 || value.length() > 128) { return "Mật khẩu phải có 8–128 ký tự."; }
        if (!upper(value) || !lower(value) || !digit(value) || !symbol(value)) {
            return "Mật khẩu phải có chữ hoa, chữ thường, chữ số và ký tự đặc biệt.";
        }
        return "";
    }

    public static boolean upper(String value) { return value.chars().anyMatch(c -> c >= 'A' && c <= 'Z'); }
    public static boolean lower(String value) { return value.chars().anyMatch(c -> c >= 'a' && c <= 'z'); }
    public static boolean digit(String value) { return value.chars().anyMatch(c -> c >= '0' && c <= '9'); }
    public static boolean symbol(String value) {
        return value.chars().anyMatch(c -> c >= '!' && c <= '~' && !Character.isLetterOrDigit(c));
    }

    public static String email(String raw) {
        String value = trim(raw);
        if (value.isEmpty()) { return "Vui lòng nhập email."; }
        if (value.length() > 254) { return "Email không được vượt quá 254 ký tự."; }
        return value.matches("[^@\\s]+@[^@.\\s]+(\\.[^@.\\s]+)+") && value.indexOf('\0') < 0
                && value.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                ? "" : "Vui lòng nhập email hợp lệ.";
    }

    public static String fullName(String raw) {
        String value = trim(raw);
        if (value.isEmpty()) { return "Vui lòng nhập họ tên."; }
        return value.codePointCount(0, value.length()) > 100 || value.indexOf('\0') >= 0
                ? "Họ tên không được vượt quá 100 ký tự." : "";
    }

    public static String address(String raw) {
        String value = trim(raw);
        return value.codePointCount(0, value.length()) > 255 || value.indexOf('\0') >= 0
                ? "Địa chỉ không được vượt quá 255 ký tự." : "";
    }

    public static String trim(String value) { return value == null ? "" : value.strip(); }
}
