package com.chatsystem.server.messaging;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

abstract class ReceiptCommandHandler implements SocketCommandHandler {
    private final ConversationService service;
    private final ObjectMapper mapper;

    ReceiptCommandHandler(ConversationService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @Component
    static final class Delivered extends ReceiptCommandHandler {
        Delivered(ConversationService service, ObjectMapper mapper) { super(service, mapper); }
        @Override public SocketEventType commandType() { return SocketEventType.RECEIPT_DELIVERED; }
    }

    @Component
    static final class Read extends ReceiptCommandHandler {
        Read(ConversationService service, ObjectMapper mapper) { super(service, mapper); }
        @Override public SocketEventType commandType() { return SocketEventType.RECEIPT_READ; }
    }

    @Override public boolean supportsScope(SessionScope scope) { return scope == SessionScope.USER_CLIENT; }

    private record Request(UUID conversationId, List<UUID> messageIds, UUID upToMessageId) {}

    @Override
    public void handle(SocketConnection connection, SocketCommand<JsonNode> command, SocketEventDispatcher dispatcher) {
        Request request;
        try {
            request = mapper.treeToValue(command.payload(), Request.class);
        } catch (JacksonException ex) {
            throw invalidReceipt();
        }
        if (request == null || request.conversationId() == null) throw invalidReceipt();
        boolean read = commandType() == SocketEventType.RECEIPT_READ;
        var ids = request.messageIds();
        if (read ? request.upToMessageId() == null
                : ids == null || ids.isEmpty() || ids.size() > 50 || ids.contains(null)) {
            throw invalidReceipt();
        }
        service.receipt(connection.session().userId(), request.conversationId(),
                read ? List.of() : ids, read ? request.upToMessageId() : null);
        dispatcher.sendDirect(connection, SocketEvent.ephemeral(SocketEventType.SYSTEM_ACK, UUID.randomUUID(),
                command.requestId(), Instant.now(), Map.of("conversationId", request.conversationId())));
    }

    private static ApiException invalidReceipt() {
        return new ApiException(ErrorCode.VALIDATION_ERROR, "Biên nhận tin nhắn không hợp lệ.");
    }
}
