package com.chatsystem.server.socket;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketSessionRevokedPayload;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionRevocationPublisher;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Thread-safe in-memory registry of active TCP Socket connections partitioned by {@link SessionScope}. */
@Component
public class SocketSessionRegistry implements SessionRevocationPublisher {
    private static final Logger LOG = LoggerFactory.getLogger(SocketSessionRegistry.class);

    private final ConcurrentMap<String, SocketConnection> byConnectionId = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Set<SocketConnection>> bySessionId = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Set<SocketConnection>> userClientByUserId = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Set<SocketConnection>> adminByUserId = new ConcurrentHashMap<>();

    private final ObjectMapper objectMapper;
    private final Clock clock;

    public SocketSessionRegistry(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public SocketConnection register(SocketTransport transport, AuthenticatedSession session) {
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(session, "session");
        SocketConnection connection = new SocketConnection(transport, session, clock.instant(), objectMapper, clock);
        byConnectionId.put(connection.connectionId(), connection);
        bySessionId.computeIfAbsent(session.sessionId(), ignored -> ConcurrentHashMap.newKeySet()).add(connection);
        targetScopeMap(session.scope())
                .computeIfAbsent(session.userId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(connection);
        return connection;
    }

    public SocketConnection unregister(String connectionId) {
        if (connectionId == null) {
            return null;
        }
        SocketConnection connection = byConnectionId.remove(connectionId);
        if (connection == null) {
            return null;
        }
        AuthenticatedSession session = connection.session();
        removeFromBucket(bySessionId, session.sessionId(), connection);
        removeFromBucket(targetScopeMap(session.scope()), session.userId(), connection);
        return connection;
    }

    public SocketConnection findByConnectionId(String connectionId) {
        return connectionId == null ? null : byConnectionId.get(connectionId);
    }

    public Collection<SocketConnection> allConnections() {
        return List.copyOf(byConnectionId.values());
    }

    public List<SocketConnection> userClientConnections(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        Set<SocketConnection> set = userClientByUserId.get(userId);
        return set == null ? List.of() : List.copyOf(set);
    }

    public List<SocketConnection> allAdminConnections() {
        List<SocketConnection> result = new ArrayList<>();
        adminByUserId.values().forEach(result::addAll);
        return result;
    }

    public boolean hasActiveUserClientConnections(UUID userId) {
        Set<SocketConnection> set = userClientByUserId.get(userId);
        return set != null && !set.isEmpty();
    }

    @Override
    public void publishSessionRevoked(UUID sessionId, SessionRevocationReason reason, String message) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        Set<SocketConnection> connections = bySessionId.get(sessionId);
        if (connections == null || connections.isEmpty()) {
            return;
        }
        String payloadJson = serializeRevokedEvent(sessionId, reason, message);
        SocketCloseCode closeCode = closeCodeFor(reason);
        for (SocketConnection connection : List.copyOf(connections)) {
            sendRevokedAndClose(connection, payloadJson, closeCode, message);
        }
    }

    public void revokeConnection(SocketConnection connection, SessionRevocationReason reason, String message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        String payloadJson = serializeRevokedEvent(connection.session().sessionId(), reason, message);
        sendRevokedAndClose(connection, payloadJson, closeCodeFor(reason), message);
    }

    private void sendRevokedAndClose(
            SocketConnection connection,
            String payloadJson,
            SocketCloseCode closeCode,
            String message
    ) {
        if (payloadJson != null) {
            connection.sendText(payloadJson);
        }
        connection.close(closeCode, message);
    }

    private String serializeRevokedEvent(UUID sessionId, SessionRevocationReason reason, String message) {
        SocketEvent<SocketSessionRevokedPayload> event = SocketEvent.ephemeral(
                SocketEventType.SESSION_REVOKED,
                UUID.randomUUID(),
                null,
                clock.instant(),
                new SocketSessionRevokedPayload(sessionId, reason, message)
        );
        return serializeQuietly(event);
    }

    private ConcurrentMap<UUID, Set<SocketConnection>> targetScopeMap(SessionScope scope) {
        return scope == SessionScope.ADMIN_APP ? adminByUserId : userClientByUserId;
    }

    private String serializeQuietly(SocketEvent<?> event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JacksonException ex) {
            LOG.warn("Failed serializing session.revoked frame: {}", ex.getMessage());
            return null;
        }
    }

    private static SocketCloseCode closeCodeFor(SessionRevocationReason reason) {
        return switch (reason) {
            case ADMIN_NEW_LOGIN -> SocketCloseCode.ADMIN_SESSION_REPLACED;
            case ACCOUNT_LOCKED, ACCOUNT_DELETED -> SocketCloseCode.ACCOUNT_RESTRICTED;
            case PASSWORD_CHANGED, LOGOUT -> SocketCloseCode.SESSION_REVOKED;
        };
    }

    private static void removeFromBucket(
            ConcurrentMap<UUID, Set<SocketConnection>> map,
            UUID key,
            SocketConnection connection
    ) {
        map.computeIfPresent(key, (ignored, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set;
        });
    }
}
