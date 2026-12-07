package com.chatsystem.server.messaging;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.server.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

record MessageCursor(Instant time, UUID id) {
    String encode() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (time + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    static MessageCursor decode(String value) {
        if (value == null) return null;
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            return new MessageCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.INVALID_CURSOR, "Con trỏ lịch sử không hợp lệ.");
        }
    }
}
