package com.chatsystem.server.admin;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.server.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/** Opaque keyset cursor for {@code login_logs (login_at DESC, id DESC)} pagination ({@code A-05}, {@code A-07}). */
public record LoginLogCursor(Instant loggedInAt, UUID id) {
    public LoginLogCursor {
        Objects.requireNonNull(loggedInAt, "loggedInAt");
        Objects.requireNonNull(id, "id");
    }

    public String encode() {
        String raw = loggedInAt.getEpochSecond() + ":" + loggedInAt.getNano() + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static LoginLogCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(cursor.strip());
            String[] parts = new String(bytes, StandardCharsets.UTF_8).split(":", -1);
            if (parts.length != 3) {
                throw invalidCursor();
            }
            long seconds = Long.parseLong(parts[0]);
            int nanos = Integer.parseInt(parts[1]);
            if (nanos < 0 || nanos >= 1_000_000_000) {
                throw invalidCursor();
            }
            return new LoginLogCursor(Instant.ofEpochSecond(seconds, nanos), UUID.fromString(parts[2]));
        } catch (IllegalArgumentException | ArithmeticException ex) {
            throw invalidCursor();
        }
    }

    private static ApiException invalidCursor() {
        return new ApiException(ErrorCode.INVALID_CURSOR, "Con trỏ phân trang nhật ký không hợp lệ.");
    }
}
