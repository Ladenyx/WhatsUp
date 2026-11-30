package com.chatsystem.server.auth;

import com.chatsystem.common.socket.SessionRevocationReason;
import java.util.UUID;

/** Pushes live {@code session.revoked} frames and closes affected TCP Socket connections. */
public interface SessionRevocationPublisher {
    void publishSessionRevoked(UUID sessionId, SessionRevocationReason reason, String message);
}
