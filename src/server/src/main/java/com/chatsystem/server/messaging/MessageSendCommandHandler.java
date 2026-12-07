package com.chatsystem.server.messaging;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.messaging.SendMessageAckDto;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.common.socket.*;
import com.chatsystem.server.socket.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class MessageSendCommandHandler implements SocketCommandHandler {
    private final ConversationService service;
    private final ObjectMapper mapper;
    private final UserEventLog log;

    public MessageSendCommandHandler(ConversationService service,ObjectMapper mapper,UserEventLog log) {
        this.service=service;this.mapper=mapper;this.log=log;
    }
    @Override public SocketEventType commandType() { return SocketEventType.MESSAGE_SEND; }
    @Override public boolean supportsScope(SessionScope scope) { return scope==SessionScope.USER_CLIENT; }
    @Override public void handle(SocketConnection connection,SocketCommand<JsonNode> command,SocketEventDispatcher dispatcher) {
        var request=mapper.treeToValue(command.payload(),SendMessageRequest.class);
        var message=service.send(connection.session().userId(),connection.session().deviceId(),request,command.requestId());
        long seq=Math.max(1,log.latestSeq(connection.session().userId()));
        var ack=new SendMessageAckDto(message.id(),message.conversationId(),message.createdAt(),message.state(),seq);
        // Sequenced ACK uses the existing dispatcher; its seq is allocated per user.
        dispatcher.sendToUser(connection.session().userId(),SocketEventType.MESSAGE_ACK,command.requestId(),ack,null);
    }
}
