package com.chatsystem.server.socket;

import com.chatsystem.common.socket.SocketFrameCodec;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** {@link SocketTransport} backed by a JDK {@link Socket} using length-prefixed UTF-8 JSON framing. */
public final class TcpSocketTransport implements SocketTransport {
    private final String id = UUID.randomUUID().toString();
    private final Socket socket;
    private final DataOutputStream out;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public TcpSocketTransport(Socket socket, DataOutputStream out) {
        this.socket = Objects.requireNonNull(socket, "socket");
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean isOpen() {
        return !closed.get() && !socket.isClosed();
    }

    @Override
    public void sendFrame(String json) throws IOException {
        if (!isOpen()) {
            throw new IOException("Socket transport is closed");
        }
        SocketFrameCodec.writeFrame(out, json);
    }

    @Override
    public void close() throws IOException {
        if (closed.compareAndSet(false, true)) {
            socket.close();
        }
    }
}
