package com.chatsystem.common.socket;

/** Payload for {@code system.close} sent by the server immediately before closing a TCP socket. */
public record SocketClosePayload(int code, String reason) {
    public SocketClosePayload {
        if (code <= 0) {
            throw new IllegalArgumentException("code must be > 0, got: " + code);
        }
        reason = reason == null ? "" : reason;
    }
}
