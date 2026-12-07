package com.chatsystem.server.socket;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class SystemPingCommandHandler implements SocketCommandHandler {
    private final Clock clock;

    public SystemPingCommandHandler(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public SocketEventType commandType() {
        return SocketEventType.SYSTEM_PING;
    }

    @Override
    public boolean supportsScope(SessionScope scope) {
        return scope == SessionScope.USER_CLIENT || scope == SessionScope.ADMIN_APP;
    }

    @Override
    public void handle(SocketConnection connection, SocketCommand<JsonNode> command, SocketEventDispatcher dispatcher) {
        SocketEvent<Map<String, Object>> pong = SocketEvent.ephemeral(
                SocketEventType.SYSTEM_PONG,
                UUID.randomUUID(),
                command.requestId(),
                clock.instant(),
                Map.of("serverTime", clock.instant())
        );
        dispatcher.sendDirect(connection, pong);
    }
}
