package com.chatsystem.server.messaging;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.*;
import com.chatsystem.server.socket.SocketCommandHandler;
import com.chatsystem.server.socket.SocketConnection;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class TypingCommandHandler implements SocketCommandHandler {
    private final ConversationRepository repository;
    private final ObjectMapper mapper;
    private final Clock clock;

    public TypingCommandHandler(ConversationRepository repository, ObjectMapper mapper, Clock clock) {
        this.repository = repository;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override public SocketEventType commandType() { return SocketEventType.TYPING_UPDATE; }
    @Override public boolean supportsScope(SessionScope scope) { return scope == SessionScope.USER_CLIENT; }

    @Override
    public void handle(SocketConnection connection, SocketCommand<JsonNode> command, SocketEventDispatcher dispatcher) {
        if (!command.payload().path("typing").isBoolean()) return;
        SocketTypingUpdatePayload update;
        try {
            update = mapper.treeToValue(command.payload(), SocketTypingUpdatePayload.class);
        } catch (JacksonException | IllegalArgumentException invalid) {
            return;
        }
        UUID conversation = update.conversationId();
        var session = connection.session();
        UUID sender = session.userId();
        var now = clock.instant();
        var event = new SocketTypingChangedPayload(conversation, sender, session.fullName(), update.typing(),
                update.typing() ? now.plusSeconds(5) : now);
        if (repository.isGroup(conversation)) {
            if (!repository.isCurrentGroupMember(conversation, sender)) return;
            for (UUID member : repository.groupMembers(conversation)) {
                if (member.equals(sender)) continue;
                dispatcher.sendToUser(member, SocketEventType.TYPING_CHANGED, null, event,
                        () -> repository.isCurrentGroupMember(conversation, member));
            }
        } else {
            repository.findDirectPeer(conversation, sender)
                    .filter(peer -> !repository.isBlocked(sender, peer))
                    .ifPresent(peer -> dispatcher.sendToUser(peer, SocketEventType.TYPING_CHANGED, null, event, null));
        }
    }
}
