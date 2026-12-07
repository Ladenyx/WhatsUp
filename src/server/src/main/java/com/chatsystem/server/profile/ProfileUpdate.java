package com.chatsystem.server.profile;

import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.server.api.ApiException;
import java.time.LocalDate;

final class ProfileUpdate {
    static ProfileUpdateRequest validate(ProfileUpdateRequest request, LocalDate today) {
        if (request == null) {
            throw invalid("fullName", "Thiếu thông tin hồ sơ.");
        }
        String name = request.fullName() == null ? "" : trimWhitespace(request.fullName());
        String address = request.address() == null ? null : trimWhitespace(request.address());
        if (name.isBlank() || name.indexOf('\0') >= 0 || name.codePointCount(0, name.length()) > 100) {
            throw invalid("fullName", "Họ tên phải có từ 1 đến 100 ký tự.");
        }
        if (address != null && (address.indexOf('\0') >= 0 || address.codePointCount(0, address.length()) > 255)) {
            throw invalid("address", "Địa chỉ không được vượt quá 255 ký tự.");
        }
        if (request.dateOfBirth() != null
                && (request.dateOfBirth().getYear() < 1 || request.dateOfBirth().isAfter(today))) {
            throw invalid("dateOfBirth", "Ngày sinh không hợp lệ.");
        }
        return new ProfileUpdateRequest(name, address == null || address.isBlank() ? null : address,
                request.dateOfBirth(), request.gender());
    }

    private static ApiException invalid(String field, String message) {
        return ApiException.validation(field, "VALIDATION_FAILED", message);
    }

    private static String trimWhitespace(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isWhitespace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value) || value == '\u0085';
    }
}
