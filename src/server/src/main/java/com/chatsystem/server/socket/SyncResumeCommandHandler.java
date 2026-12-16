package com.chatsystem.server.socket;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.messaging.SyncEventsResponse;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketSyncResumePayload;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.e2ee.E2eeRepository;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class SyncResumeCommandHandler implements SocketCommandHandler {
    private final UserEventLog userEventLog;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final E2eeRepository devices;

    public SyncResumeCommandHandler(UserEventLog userEventLog, ObjectMapper objectMapper, Clock clock, E2eeRepository devices) {
        this.devices = devices;
        this.userEventLog = Objects.requireNonNull(userEventLog, "userEventLog");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public SocketEventType commandType() {
        return SocketEventType.SYNC_RESUME;
    }

    @Override
    public boolean supportsScope(SessionScope scope) {
        return scope == SessionScope.USER_CLIENT;
    }

    @Override
    public void handle(SocketConnection connection, SocketCommand<JsonNode> command, SocketEventDispatcher dispatcher) {
        SocketSyncResumePayload resume;
        try {
            resume = objectMapper.treeToValue(command.payload(), SocketSyncResumePayload.class);
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Payload sync.resume không hợp lệ.");
        }
        SyncEventsResponse batch = userEventLog.fetchAfter(
                connection.session().userId(),
                resume.lastAckedSeq(),
                resume.limit(),
                event -> event.eventType() != SocketEventType.E2EE_DEVICE_TRUST_REQUESTED
                        || devices.canReplayTrustRequest(connection.session().userId(),
                                connection.session().deviceId(), event.payload().get("deviceId"))
        );
        SocketEvent<SyncEventsResponse> response = SocketEvent.ephemeral(
                SocketEventType.SYNC_BATCH,
                UUID.randomUUID(),
                command.requestId(),
                clock.instant(),
                batch
        );
        dispatcher.sendDirect(connection, response);
    }
}
