package com.chatsystem.desktop.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketClosePayload;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketConnectedPayload;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketFrameCodec;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SocketClientTest {
    private static final TypeReference<SocketCommand<JsonNode>> COMMAND_TYPE = new TypeReference<>() {
    };

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void authenticatesAndSerializesConcurrentSendCommandCalls() throws Exception {
        BlockingQueue<SocketCommand<JsonNode>> receivedCommands = new LinkedBlockingQueue<>();

        try (ServerSocket serverSocket = new ServerSocket()) {
            serverSocket.bind(new InetSocketAddress("127.0.0.1", 0));
            int port = serverSocket.getLocalPort();

            Thread serverThread = Thread.ofVirtual().start(() -> {
                try (Socket accepted = serverSocket.accept()) {
                    DataInputStream in = new DataInputStream(new BufferedInputStream(accepted.getInputStream()));
                    DataOutputStream out = new DataOutputStream(new BufferedOutputStream(accepted.getOutputStream()));

                    String authRaw = SocketFrameCodec.readFrame(in);
                    SocketCommand<JsonNode> authCmd = jsonMapper.readValue(authRaw, COMMAND_TYPE);
                    receivedCommands.add(authCmd);

                    SocketEvent<SocketConnectedPayload> connected = SocketEvent.ephemeral(
                            SocketEventType.SYSTEM_CONNECTED,
                            UUID.randomUUID(),
                            authCmd.requestId(),
                            Instant.now(),
                            new SocketConnectedPayload(
                                    UUID.randomUUID(),
                                    UUID.randomUUID(),
                                    SessionScope.USER_CLIENT,
                                    0L,
                                    Instant.now(),
                                    25
                            )
                    );
                    SocketFrameCodec.writeFrame(out, jsonMapper.writeValueAsString(connected));

                    String raw;
                    while ((raw = SocketFrameCodec.readFrame(in)) != null) {
                        receivedCommands.add(jsonMapper.readValue(raw, COMMAND_TYPE));
                    }
                } catch (Exception ignored) {
                    // Socket closed by test cleanup.
                }
            });

            ClientConfig config = socketConfig(port);
            try (SocketClient client = new SocketClient(config, authenticatedStore())) {
                client.connect().get(3, TimeUnit.SECONDS);

                CompletableFuture<Void> first = client.sendCommand(SocketEventType.SYSTEM_PING, Map.of("n", 1));
                CompletableFuture<Void> second = client.sendCommand(SocketEventType.SYSTEM_PING, Map.of("n", 2));
                first.get(3, TimeUnit.SECONDS);
                second.get(3, TimeUnit.SECONDS);

                SocketCommand<JsonNode> c0 = receivedCommands.poll(3, TimeUnit.SECONDS);
                SocketCommand<JsonNode> c1 = receivedCommands.poll(3, TimeUnit.SECONDS);
                SocketCommand<JsonNode> c2 = receivedCommands.poll(3, TimeUnit.SECONDS);

                assertEquals(SocketEventType.SYSTEM_AUTH, c0.eventType());
                assertEquals(SocketEventType.SYSTEM_PING, c1.eventType());
                assertEquals(1, c1.payload().get("n").asInt());
                assertEquals(SocketEventType.SYSTEM_PING, c2.eventType());
                assertEquals(2, c2.payload().get("n").asInt());
            }
            serverThread.join(2_000);
        }
    }

    @Test
    void closesBlockedHandshakeCleanlyAndHandlesNonReconnectableCloseSafely() throws Exception {
        // 1. Closing SocketClient while handshake waits for server response closes cleanly without hanging
        CountDownLatch authReceived = new CountDownLatch(1);
        CountDownLatch serverFinished = new CountDownLatch(1);
        try (ServerSocket serverSocket = new ServerSocket()) {
            serverSocket.bind(new InetSocketAddress("127.0.0.1", 0));
            Thread.ofVirtual().start(() -> {
                try (Socket accepted = serverSocket.accept()) {
                    DataInputStream in = new DataInputStream(new BufferedInputStream(accepted.getInputStream()));
                    SocketFrameCodec.readFrame(in);
                    authReceived.countDown();
                    // Wait until client closes the socket
                    SocketFrameCodec.readFrame(in);
                } catch (Exception ignored) {
                } finally {
                    serverFinished.countDown();
                }
            });

            SocketClient client = new SocketClient(socketConfig(serverSocket.getLocalPort()), authenticatedStore());
            CompletableFuture<Void> connectFuture = client.connect();
            assertTrue(authReceived.await(3, TimeUnit.SECONDS));
            client.close();
            connectFuture.get(3, TimeUnit.SECONDS);
            assertTrue(serverFinished.await(3, TimeUnit.SECONDS));
        }

        // 2. Non-reconnectable system.close notifies listener and never schedules reconnect
        AtomicInteger acceptCount = new AtomicInteger(0);
        CountDownLatch closeNotified = new CountDownLatch(1);
        List<SocketCloseCode> nonReconnectable = new CopyOnWriteArrayList<>();

        try (ServerSocket serverSocket = new ServerSocket()) {
            serverSocket.bind(new InetSocketAddress("127.0.0.1", 0));
            Thread.ofVirtual().start(() -> {
                try (Socket accepted = serverSocket.accept()) {
                    acceptCount.incrementAndGet();
                    DataInputStream in = new DataInputStream(new BufferedInputStream(accepted.getInputStream()));
                    DataOutputStream out = new DataOutputStream(new BufferedOutputStream(accepted.getOutputStream()));

                    SocketCommand<JsonNode> authCmd = jsonMapper.readValue(SocketFrameCodec.readFrame(in), COMMAND_TYPE);
                    SocketFrameCodec.writeFrame(out, jsonMapper.writeValueAsString(SocketEvent.ephemeral(
                            SocketEventType.SYSTEM_CONNECTED,
                            UUID.randomUUID(),
                            authCmd.requestId(),
                            Instant.now(),
                            new SocketConnectedPayload(
                                    UUID.randomUUID(),
                                    UUID.randomUUID(),
                                    SessionScope.ADMIN_APP,
                                    0L,
                                    Instant.now(),
                                    25
                            )
                    )));
                    SocketFrameCodec.writeFrame(out, jsonMapper.writeValueAsString(SocketEvent.ephemeral(
                            SocketEventType.SYSTEM_CLOSE,
                            UUID.randomUUID(),
                            null,
                            Instant.now(),
                            new SocketClosePayload(SocketCloseCode.ADMIN_SESSION_REPLACED.code(), "Replaced")
                    )));
                } catch (Exception ignored) {
                }
            });

            SocketClient reconnectClient = new SocketClient(socketConfig(serverSocket.getLocalPort()), authenticatedStore());
            reconnectClient.addNonReconnectableCloseListener(code -> {
                nonReconnectable.add(code);
                closeNotified.countDown();
            });
            reconnectClient.connect().get(3, TimeUnit.SECONDS);

            assertTrue(closeNotified.await(3, TimeUnit.SECONDS));
            assertEquals(List.of(SocketCloseCode.ADMIN_SESSION_REPLACED), nonReconnectable);
            assertEquals(1, acceptCount.get());
            assertDoesNotThrow(reconnectClient::close);
        }
    }

    private static ClientConfig socketConfig(int port) {
        return new ClientConfig(
                URI.create("http://127.0.0.1:8080"),
                "127.0.0.1",
                port,
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                null,
                null
        );
    }

    private static ClientSessionStore authenticatedStore() {
        ClientSessionStore store = new ClientSessionStore();
        store.updateSession(
                "opaque-token",
                new SessionInfo(
                        UUID.randomUUID(),
                        SessionScope.USER_CLIENT,
                        Instant.parse("2026-11-28T01:00:00Z"),
                        new AuthenticatedUserSummary(
                                UUID.randomUUID(), "alice", "Alice", "alice@example.test",
                                UserRole.USER, AccountStatus.ACTIVE, true
                        )
                )
        );
        return store;
    }
}
