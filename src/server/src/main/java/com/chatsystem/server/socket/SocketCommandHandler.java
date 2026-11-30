package com.chatsystem.server.socket;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketEventType;
import tools.jackson.databind.JsonNode;

/** Strategy interface for handling an individual {@code CLIENT_TO_SERVER} TCP Socket command. */
public interface SocketCommandHandler {
    SocketEventType commandType();

    boolean supportsScope(SessionScope scope);

    void handle(SocketConnection connection, SocketCommand<JsonNode> command, SocketEventDispatcher dispatcher);
}
