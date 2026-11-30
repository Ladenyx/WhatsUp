package com.chatsystem.server.socket;

import java.io.IOException;

/** Transport abstraction for a connected TCP Socket allowing unit tests without real network sockets. */
public interface SocketTransport {
    String id();

    boolean isOpen();

    void sendFrame(String json) throws IOException;

    void close() throws IOException;
}
