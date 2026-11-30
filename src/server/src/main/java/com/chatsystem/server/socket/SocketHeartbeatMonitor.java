package com.chatsystem.server.socket;

import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.server.config.ChatServerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Closes idle TCP Socket connections that exceed the configured heartbeat timeout (default 60s). */
@Component
public class SocketHeartbeatMonitor {
    private final SocketSessionRegistry sessionRegistry;
    private final Duration heartbeatTimeout;
    private final Clock clock;

    public SocketHeartbeatMonitor(
            SocketSessionRegistry sessionRegistry,
            ChatServerProperties properties,
            Clock clock
    ) {
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry");
        this.heartbeatTimeout = Duration.ofSeconds(
                Objects.requireNonNull(properties, "properties").socket().heartbeatTimeoutSec()
        );
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Scheduled(fixedDelay = 5_000L)
    public void sweepIdleConnections() {
        Instant cutoff = clock.instant().minus(heartbeatTimeout);
        for (SocketConnection connection : sessionRegistry.allConnections()) {
            if (connection.lastActivityAt().isBefore(cutoff)) {
                connection.close(SocketCloseCode.HEARTBEAT_TIMEOUT, "Heartbeat timeout");
            }
        }
    }
}
