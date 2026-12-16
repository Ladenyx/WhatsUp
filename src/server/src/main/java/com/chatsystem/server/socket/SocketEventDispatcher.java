package com.chatsystem.server.socket;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.auth.SessionAuthenticator;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Fan-out dispatcher that sequences durable events only after permission checks and re-verifies live sessions. */
@Component
public class SocketEventDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(SocketEventDispatcher.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final SocketSessionRegistry sessionRegistry;
    private final SessionAuthenticator authenticator;
    private final UserEventLog userEventLog;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public SocketEventDispatcher(
            SocketSessionRegistry sessionRegistry,
            SessionAuthenticator authenticator,
            UserEventLog userEventLog,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry");
        this.authenticator = Objects.requireNonNull(authenticator, "authenticator");
        this.userEventLog = Objects.requireNonNull(userEventLog, "userEventLog");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public boolean sendDirect(SocketConnection connection, SocketEvent<?> event) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(event, "event");
        String json = serialize(event);
        return json != null && connection.sendText(json);
    }

    public Optional<SocketEvent<?>> sendToUser(
            UUID userId,
            SocketEventType type,
            UUID requestId,
            Object payload,
            BooleanSupplier permissionCheck
    ) {
        return sendToDevices(userId, type, requestId, payload, permissionCheck, ignored -> true);
    }

    public Optional<SocketEvent<?>> sendToDevices(UUID userId, SocketEventType type, UUID requestId,
            Object payload, BooleanSupplier permissionCheck, java.util.function.Predicate<UUID> recipient) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(payload, "payload");
        if (permissionCheck != null && !permissionCheck.getAsBoolean()) {
            return Optional.empty();
        }
        SocketEvent<?> event = createUserEvent(userId, type, requestId, payload);
        String json = serialize(event);
        if (json == null) {
            return Optional.of(event);
        }
        for (SocketConnection connection : sessionRegistry.userClientConnections(userId)) {
            if (!recipient.test(connection.session().deviceId())) continue;
            if (!authenticator.isSessionStillActive(connection.session().sessionId())) {
                sessionRegistry.revokeConnection(
                        connection,
                        SessionRevocationReason.LOGOUT,
                        "Phiên đăng nhập không còn hiệu lực."
                );
                continue;
            }
            connection.sendText(json);
        }
        return Optional.of(event);
    }

    public void sendToAdminApps(SocketEventType type, Object payload) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(payload, "payload");
        if (type.sequenced() || !type.wireName().startsWith("admin.")) {
            throw new IllegalArgumentException("Admin push requires ephemeral admin.* SocketEventType: " + type);
        }
        SocketEvent<Object> event = SocketEvent.ephemeral(type, UUID.randomUUID(), null, clock.instant(), payload);
        String json = serialize(event);
        if (json == null) {
            return;
        }
        for (SocketConnection connection : sessionRegistry.allAdminConnections()) {
            if (connection.session().scope() != SessionScope.ADMIN_APP
                    || connection.session().role() != com.chatsystem.common.domain.UserRole.ADMIN) {
                continue;
            }
            if (!authenticator.isSessionStillActive(connection.session().sessionId())) {
                sessionRegistry.revokeConnection(
                        connection,
                        SessionRevocationReason.LOGOUT,
                        "Phiên đăng nhập không còn hiệu lực."
                );
                continue;
            }
            connection.sendText(json);
        }
    }

    private SocketEvent<?> createUserEvent(UUID userId, SocketEventType type, UUID requestId, Object payload) {
        if (type.sequenced()) {
            Map<String, Object> payloadMap = objectMapper.convertValue(payload, MAP_TYPE);
            return userEventLog.append(userId, type, requestId, payloadMap);
        }
        return SocketEvent.ephemeral(type, UUID.randomUUID(), requestId, clock.instant(), payload);
    }

    private String serialize(SocketEvent<?> event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JacksonException ex) {
            LOG.error("Failed serializing SocketEvent {}: {}", event.type(), ex.getMessage());
            return null;
        }
    }
}
