package com.chatsystem.server.mail;

import java.util.Objects;

/** Outcome of an outbound email delivery attempt without throwing across persistence boundaries. */
public record EmailDeliveryResult(boolean sent, String errorMessage) {
    public EmailDeliveryResult {
        if (sent && errorMessage != null) {
            throw new IllegalArgumentException("errorMessage must be null when sent is true");
        }
        if (!sent && (errorMessage == null || errorMessage.isBlank())) {
            throw new IllegalArgumentException("errorMessage must be non-blank when sent is false");
        }
    }

    public static EmailDeliveryResult ok() {
        return new EmailDeliveryResult(true, null);
    }

    public static EmailDeliveryResult failed(String errorMessage) {
        String sanitized = (errorMessage == null || errorMessage.isBlank())
                ? "Không thể gửi email qua máy chủ SMTP."
                : Objects.requireNonNull(errorMessage).strip();
        return new EmailDeliveryResult(false, sanitized);
    }
}
