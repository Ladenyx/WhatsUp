package com.chatsystem.common.socket;

import com.chatsystem.common.api.ApiHeaders;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 4-byte big-endian length-prefixed UTF-8 JSON framing codec over plain TCP {@link java.net.Socket} streams.
 */
public final class SocketFrameCodec {
    public static final int MAX_FRAME_BYTES = ApiHeaders.MAX_SPAM_REPORT_BYTES;

    private SocketFrameCodec() {
    }

    public static void writeFrame(DataOutputStream out, String utf8Json) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(utf8Json, "utf8Json");
        byte[] bytes = utf8Json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > MAX_FRAME_BYTES) {
            throw new IOException("Socket frame byte length out of range: " + bytes.length);
        }
        out.writeInt(bytes.length);
        out.write(bytes);
        out.flush();
    }

    /**
     * Reads the next length-prefixed UTF-8 frame, returning {@code null} on a clean EOF before the header.
     */
    public static String readFrame(DataInputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        int length;
        try {
            length = in.readInt();
        } catch (EOFException eof) {
            return null;
        }
        if (length <= 0 || length > MAX_FRAME_BYTES) {
            throw new IOException("Invalid socket frame length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
