package com.chatsystem.common.socket;

/** Application-specific TCP Socket close codes defined in {@code socket-protocol.md}. */
public enum SocketCloseCode {
    NORMAL_CLOSURE(1000, false),
    UNAUTHORIZED(4001, false),
    SESSION_REVOKED(4002, false),
    ACCOUNT_RESTRICTED(4003, false),
    ADMIN_SESSION_REPLACED(4004, false),
    HEARTBEAT_TIMEOUT(4008, true),
    RESYNC_REQUIRED(4009, true);

    private final int code;
    private final boolean reconnectable;

    SocketCloseCode(int code, boolean reconnectable) {
        this.code = code;
        this.reconnectable = reconnectable;
    }

    public int code() {
        return code;
    }

    public boolean reconnectable() {
        return reconnectable;
    }

    public static SocketCloseCode fromCode(int code) {
        for (SocketCloseCode candidate : values()) {
            if (candidate.code == code) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Unknown Socket close code: " + code);
    }
}
