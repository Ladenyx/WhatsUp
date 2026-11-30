package com.chatsystem.server.socket;

import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketClosePayload;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Thread-safe wrapper around a live TCP {@link SocketTransport} tracking its authenticated session and activity. */
public final class SocketConnection {
    private static final Logger LOG = LoggerFactory.getLogger(SocketConnection.class);
    private static final int MAX_CLOSE_REASON_BYTES = 120;

    private final SocketTransport transport;
    private final AuthenticatedSession session;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Object sendLock = new Object();
    private final AtomicBoolean closing = new AtomicBoolean(false);
    private volatile Instant lastActivityAt;

    public SocketConnection(
            SocketTransport transport,
            AuthenticatedSession session,
            Instant connectedAt,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.session = Objects.requireNonNull(session, "session");
        this.lastActivityAt = Objects.requireNonNull(connectedAt, "connectedAt");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public String connectionId() {
        return transport.id();
    }

    public AuthenticatedSession session() {
        return session;
    }

    public Instant lastActivityAt() {
        return lastActivityAt;
    }

    public void touch(Instant now) {
        lastActivityAt = Objects.requireNonNull(now, "now");
    }

    public boolean isOpen() {
        return !closing.get() && transport.isOpen();
    }

    public boolean sendText(String json) {
        Objects.requireNonNull(json, "json");
        synchronized (sendLock) {
            if (!isOpen()) {
                return false;
            }
            try {
                transport.sendFrame(json);
                return true;
            } catch (IOException | IllegalStateException ex) {
                LOG.debug("Failed sending socket frame to {}: {}", transport.id(), ex.getMessage());
                return false;
            }
        }
    }

    public void close(SocketCloseCode closeCode, String reason) {
        Objects.requireNonNull(closeCode, "closeCode");
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        synchronized (sendLock) {
            closeRaw(transport, closeCode, reason, objectMapper, clock);
        }
    }

    public static void closeRaw(
            SocketTransport transport,
            SocketCloseCode closeCode,
            String reason,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(closeCode, "closeCode");
        Objects.requireNonNull(objectMapper, "objectMapper");
        Objects.requireNonNull(clock, "clock");
        if (!transport.isOpen()) {
            return;
        }
        try {
            SocketEvent<SocketClosePayload> closeEvent = SocketEvent.ephemeral(
                    SocketEventType.SYSTEM_CLOSE,
                    UUID.randomUUID(),
                    null,
                    clock.instant(),
                    new SocketClosePayload(closeCode.code(), truncateUtf8(reason))
            );
            transport.sendFrame(objectMapper.writeValueAsString(closeEvent));
        } catch (IOException | JacksonException | IllegalStateException ex) {
            LOG.debug("Failed sending system.close to {}: {}", transport.id(), ex.getMessage());
        }
        try {
            transport.close();
        } catch (IOException | IllegalStateException ex) {
            LOG.debug("Failed closing socket {}: {}", transport.id(), ex.getMessage());
        }
    }

    private static String truncateUtf8(String reason) {
        if (reason == null || reason.isBlank()) {
            return "";
        }
        String trimmed = reason.trim();
        byte[] bytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= MAX_CLOSE_REASON_BYTES) {
            return trimmed;
        }
        int end = trimmed.length();
        while (end > 0 && trimmed.substring(0, end).getBytes(StandardCharsets.UTF_8).length > MAX_CLOSE_REASON_BYTES) {
            end--;
        }
        return trimmed.substring(0, end);
    }
}
