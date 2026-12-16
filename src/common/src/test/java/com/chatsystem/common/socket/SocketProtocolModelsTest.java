package com.chatsystem.common.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chatsystem.common.domain.MessageDeliveryState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class SocketProtocolModelsTest {
    private static final Instant NOW = Instant.parse("2026-11-15T03:00:00Z");

    @Test
    void typingFramesRoundTripWithoutSequenceNumbers() {
        var json = JsonMapper.builder().build();
        UUID conversation = UUID.randomUUID();
        var command = SocketCommand.of(SocketEventType.TYPING_UPDATE, UUID.randomUUID(), NOW,
                new SocketTypingUpdatePayload(conversation, true));
        assertEquals("typing.update", command.type());
        assertFalse(command.eventType().sequenced());
        assertEquals(command, json.readValue(json.writeValueAsBytes(command),
                new TypeReference<SocketCommand<SocketTypingUpdatePayload>>() {}));

        var event = SocketEvent.ephemeral(SocketEventType.TYPING_CHANGED, UUID.randomUUID(), null, NOW,
                new SocketTypingChangedPayload(conversation, UUID.randomUUID(), "Tuấn Kiệt", true, NOW.plusSeconds(5)));
        assertEquals("typing.changed", event.type());
        assertFalse(event.eventType().sequenced());
        assertNull(event.seq());
        assertEquals(event, json.readValue(json.writeValueAsBytes(event),
                new TypeReference<SocketEvent<SocketTypingChangedPayload>>() {}));
    }

    @Test
    void everySocketEventTypeRoundTripsByWireName() {
        for (SocketEventType type : SocketEventType.values()) {
            assertEquals(type, SocketEventType.fromWireName(type.wireName()));
        }
        assertEquals(SocketEventType.SYSTEM_AUTH, SocketEventType.fromWireName("system.auth"));
        assertEquals(SocketEventType.SYSTEM_CLOSE, SocketEventType.fromWireName("system.close"));
        assertTrue(SocketEventType.findByWireName("unknown.event").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> SocketEventType.fromWireName("unknown.event"));
    }

    @Test
    void socketCommandAllowsOnlyClientToServerTypes() {
        var command = SocketCommand.of(SocketEventType.MESSAGE_SEND, UUID.randomUUID(), NOW, Map.of("k", "v"));
        assertEquals("message.send", command.type());
        assertEquals(SocketEventType.MESSAGE_SEND, command.eventType());

        var authCommand = SocketCommand.of(
                SocketEventType.SYSTEM_AUTH,
                UUID.randomUUID(),
                NOW,
                new SocketAuthPayload("opaque-token", UUID.randomUUID())
        );
        assertEquals(SocketEventType.SYSTEM_AUTH, authCommand.eventType());

        assertThrows(IllegalArgumentException.class, () -> SocketCommand.of(
                SocketEventType.MESSAGE_CREATED, UUID.randomUUID(), NOW, Map.of()));
    }

    @Test
    void socketEventEnforcesSequencedAndEphemeralRules() {
        var sequenced = SocketEvent.sequenced(
                SocketEventType.MESSAGE_CREATED, UUID.randomUUID(), 42L, null, NOW, Map.of());
        assertEquals(42L, sequenced.seq());
        assertNull(sequenced.requestId());

        var ephemeral = SocketEvent.ephemeral(
                SocketEventType.SYSTEM_PONG, UUID.randomUUID(), UUID.randomUUID(), NOW, Map.of());
        assertNull(ephemeral.seq());

        var close = SocketEvent.ephemeral(
                SocketEventType.SYSTEM_CLOSE,
                UUID.randomUUID(),
                null,
                NOW,
                new SocketClosePayload(4001, "Unauthorized")
        );
        assertNull(close.seq());

        assertThrows(IllegalArgumentException.class, () -> SocketEvent.ephemeral(
                SocketEventType.MESSAGE_CREATED, UUID.randomUUID(), null, NOW, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> SocketEvent.sequenced(
                SocketEventType.SYSTEM_PONG, UUID.randomUUID(), 1L, null, NOW, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> SocketEvent.ephemeral(
                SocketEventType.MESSAGE_SEND, UUID.randomUUID(), null, NOW, Map.of()));
    }

    @Test
    void socketCloseCodesClassifyReconnectability() {
        assertFalse(SocketCloseCode.ADMIN_SESSION_REPLACED.reconnectable());
        assertFalse(SocketCloseCode.SESSION_REVOKED.reconnectable());
        assertTrue(SocketCloseCode.HEARTBEAT_TIMEOUT.reconnectable());
        assertTrue(SocketCloseCode.RESYNC_REQUIRED.reconnectable());
        assertEquals(SocketCloseCode.ADMIN_SESSION_REPLACED, SocketCloseCode.fromCode(4004));
    }

    @Test
    void receiptAndAuthPayloadsValidateInputs() {
        var valid = new SocketReceiptPayload(
                UUID.randomUUID(), UUID.randomUUID(), List.of(), UUID.randomUUID(), MessageDeliveryState.READ, NOW);
        assertEquals(MessageDeliveryState.READ, valid.state());

        assertThrows(IllegalArgumentException.class, () -> new SocketReceiptPayload(
                UUID.randomUUID(), UUID.randomUUID(), List.of(UUID.randomUUID()), null, MessageDeliveryState.STORED, NOW));
        assertThrows(IllegalArgumentException.class, () -> new SocketReceiptPayload(
                UUID.randomUUID(), UUID.randomUUID(), List.of(), null, MessageDeliveryState.DELIVERED, NOW));

        assertThrows(IllegalArgumentException.class, () -> new SocketAuthPayload("   ", null));
        assertThrows(IllegalArgumentException.class, () -> new SocketClosePayload(0, "bad"));
        assertEquals("", new SocketClosePayload(1000, null).reason());
    }

    @Test
    void socketFrameCodecRoundTripsMultipleUtf8FramesAndHandlesEofAndInvalidLengths() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        SocketFrameCodec.writeFrame(out, "{\"type\":\"system.ping\",\"msg\":\"Xin chào tiếng Việt\"}");
        SocketFrameCodec.writeFrame(out, "{\"type\":\"system.pong\"}");

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        assertEquals("{\"type\":\"system.ping\",\"msg\":\"Xin chào tiếng Việt\"}", SocketFrameCodec.readFrame(in));
        assertEquals("{\"type\":\"system.pong\"}", SocketFrameCodec.readFrame(in));
        assertNull(SocketFrameCodec.readFrame(in));

        ByteArrayOutputStream badLenOut = new ByteArrayOutputStream();
        new DataOutputStream(badLenOut).writeInt(SocketFrameCodec.MAX_FRAME_BYTES + 1);
        DataInputStream badLenIn = new DataInputStream(new ByteArrayInputStream(badLenOut.toByteArray()));
        assertThrows(IOException.class, () -> SocketFrameCodec.readFrame(badLenIn));

        ByteArrayOutputStream zeroLenOut = new ByteArrayOutputStream();
        new DataOutputStream(zeroLenOut).writeInt(0);
        DataInputStream zeroLenIn = new DataInputStream(new ByteArrayInputStream(zeroLenOut.toByteArray()));
        assertThrows(IOException.class, () -> SocketFrameCodec.readFrame(zeroLenIn));

        ByteArrayOutputStream truncatedOut = new ByteArrayOutputStream();
        DataOutputStream truncatedDos = new DataOutputStream(truncatedOut);
        byte[] partial = "abc".getBytes(StandardCharsets.UTF_8);
        truncatedDos.writeInt(10);
        truncatedDos.write(partial);
        DataInputStream truncatedIn = new DataInputStream(new ByteArrayInputStream(truncatedOut.toByteArray()));
        assertThrows(EOFException.class, () -> SocketFrameCodec.readFrame(truncatedIn));

        assertThrows(IOException.class, () -> SocketFrameCodec.writeFrame(
                new DataOutputStream(new ByteArrayOutputStream()), ""));
    }
}
