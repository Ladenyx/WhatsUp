package com.chatsystem.desktop.client;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.socket.SocketAuthPayload;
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
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared Raw-JSON TCP Socket client built on JDK 25 {@link Socket} with length-prefixed framing,
 * {@code system.auth} handshake, heartbeat, and exponential-backoff reconnect honoring {@link SocketCloseCode}.
 */
public final class SocketClient implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(SocketClient.class.getName());
    private static final TypeReference<SocketEvent<JsonNode>> EVENT_TYPE = new TypeReference<>() {
    };
    private static final int[] BACKOFF_SECONDS = {1, 2, 4, 8, 16, 30};

    private final ClientConfig config;
    private final ClientSessionStore sessionStore;
    private final JsonMapper jsonMapper;
    private final ScheduledExecutorService scheduler;
    private final boolean ownsScheduler;
    private final ExecutorService writeExecutor;
    private final List<Consumer<SocketEvent<JsonNode>>> eventListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<SocketCloseCode>> nonReconnectableCloseListeners = new CopyOnWriteArrayList<>();

    private final AtomicReference<ActiveSocket> activeSocket = new AtomicReference<>();
    private final AtomicReference<Socket> handshakeSocket = new AtomicReference<>();
    private final AtomicBoolean closing = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempt = new AtomicInteger(0);
    private final AtomicReference<ScheduledFuture<?>> pingTask = new AtomicReference<>();
    private final AtomicReference<ScheduledFuture<?>> reconnectTask = new AtomicReference<>();
    private final Object sendLock = new Object();
    private CompletableFuture<Void> sendTail = CompletableFuture.completedFuture(null);

    public SocketClient(ClientConfig config, ClientSessionStore sessionStore) {
        this(
                config,
                sessionStore,
                Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "chatsystem-socket-client");
                    t.setDaemon(true);
                    return t;
                }),
                true
        );
    }

    SocketClient(
            ClientConfig config,
            ClientSessionStore sessionStore,
            ScheduledExecutorService scheduler,
            boolean ownsScheduler
    ) {
        this.config = Objects.requireNonNull(config, "config");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        this.jsonMapper = JsonMapper.builder().build();
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.ownsScheduler = ownsScheduler;
        this.writeExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "chatsystem-socket-writer");
            t.setDaemon(true);
            return t;
        });
    }

    public void addEventListener(Consumer<SocketEvent<JsonNode>> listener) {
        eventListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void addNonReconnectableCloseListener(Consumer<SocketCloseCode> listener) {
        nonReconnectableCloseListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public CompletableFuture<Void> connect() {
        String token = sessionStore.sessionToken()
                .orElseThrow(() -> new IllegalStateException("Cannot connect Socket without session token"));
        closing.set(false);
        UUID deviceId = sessionStore.deviceId().orElse(null);

        return CompletableFuture.runAsync(
                () -> connectBlocking(token, deviceId),
                runnable -> Thread.ofVirtual().name("chatsystem-socket-connect").start(runnable)
        );
    }

    public CompletableFuture<Void> sendCommand(SocketEventType commandType, Object payload) {
        return sendCommand(commandType, UUID.randomUUID(), payload);
    }

    /** Allows a feature to correlate system.error/ACK with a specific request. */
    public CompletableFuture<Void> sendCommand(SocketEventType commandType, UUID requestId, Object payload) {
        Objects.requireNonNull(commandType, "commandType");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(requestId, "requestId");
        if (closing.get() || activeSocket.get() == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Socket is not connected"));
        }
        SocketCommand<Object> command = SocketCommand.of(commandType, requestId, Instant.now(), payload);
        String json;
        try {
            json = jsonMapper.writeValueAsString(command);
        } catch (JacksonException ex) {
            return CompletableFuture.failedFuture(ex);
        }
        synchronized (sendLock) {
            CompletableFuture<Void> next = sendTail
                    .handle((ignored, err) -> null)
                    .thenCompose(ignored -> sendSingleFrame(json));
            sendTail = next;
            return next;
        }
    }

    @Override
    public void close() {
        closing.set(true);
        cancelScheduledTasks();
        closeQuietly(handshakeSocket.getAndSet(null));
        ActiveSocket current = activeSocket.getAndSet(null);
        if (current != null) {
            current.closeQuietly();
        }
        writeExecutor.shutdownNow();
        if (ownsScheduler) {
            scheduler.shutdownNow();
        }
    }

    private void connectBlocking(String token, UUID deviceId) {
        Socket socket = new Socket();
        try {
            if (!handshakeSocket.compareAndSet(null, socket)) {
                closeQuietly(handshakeSocket.getAndSet(socket));
            }
            if (closing.get()) {
                closeQuietly(socket);
                return;
            }
            socket.setTcpNoDelay(true);
            socket.connect(
                    new InetSocketAddress(config.socketHost(), config.socketPort()),
                    (int) config.connectTimeout().toMillis()
            );
            socket.setSoTimeout((int) config.requestTimeout().toMillis());
            if (closing.get()) {
                closeQuietly(socket);
                return;
            }

            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            SocketCommand<SocketAuthPayload> authCommand = SocketCommand.of(
                    SocketEventType.SYSTEM_AUTH,
                    UUID.randomUUID(),
                    Instant.now(),
                    new SocketAuthPayload(token, deviceId)
            );
            SocketFrameCodec.writeFrame(out, jsonMapper.writeValueAsString(authCommand));

            String firstFrame = SocketFrameCodec.readFrame(in);
            if (firstFrame == null) {
                if (closing.get()) {
                    closeQuietly(socket);
                    return;
                }
                throw new IOException("Server closed Socket during handshake");
            }
            SocketEvent<JsonNode> firstEvent = jsonMapper.readValue(firstFrame, EVENT_TYPE);
            if (firstEvent.eventType() == SocketEventType.SYSTEM_CONNECTED) {
                socket.setSoTimeout(0);
                ActiveSocket active = new ActiveSocket(socket, out);
                if (closing.get()) {
                    active.closeQuietly();
                    return;
                }
                ActiveSocket previous = activeSocket.getAndSet(active);
                if (previous != null && previous != active) {
                    previous.closeQuietly();
                }
                reconnectAttempt.set(0);
                dispatchEvent(firstEvent);
                Thread.ofVirtual()
                        .name("chatsystem-socket-reader")
                        .start(() -> readLoop(active, in));
                return;
            }

            SocketCloseCode closeCode = resolveHandshakeCloseCode(firstEvent, socket, in);
            closeQuietly(socket);
            if (closeCode != null && !closeCode.reconnectable() && !closing.get()) {
                nonReconnectableCloseListeners.forEach(listener -> listener.accept(closeCode));
            }
            throw new IOException("Socket authentication rejected: " + firstEvent.type());
        } catch (IOException | JacksonException | IllegalArgumentException ex) {
            closeQuietly(socket);
            if (closing.get()) {
                return;
            }
            throw new CompletionException(ex);
        } finally {
            handshakeSocket.compareAndSet(socket, null);
        }
    }

    private SocketCloseCode resolveHandshakeCloseCode(
            SocketEvent<JsonNode> firstEvent,
            Socket socket,
            DataInputStream in
    ) {
        if (firstEvent.eventType() == SocketEventType.SYSTEM_CLOSE) {
            return parseCloseCode(firstEvent);
        }
        if (firstEvent.eventType() == SocketEventType.SYSTEM_ERROR) {
            try {
                socket.setSoTimeout(500);
                String trailing = SocketFrameCodec.readFrame(in);
                if (trailing != null) {
                    SocketEvent<JsonNode> closeEvent = jsonMapper.readValue(trailing, EVENT_TYPE);
                    if (closeEvent.eventType() == SocketEventType.SYSTEM_CLOSE) {
                        return parseCloseCode(closeEvent);
                    }
                }
            } catch (IOException | JacksonException | IllegalArgumentException ignored) {
                // Fall back to mapping the ApiError code.
            }
            try {
                ApiError error = jsonMapper.treeToValue(firstEvent.payload(), ApiError.class);
                if (error.code() == ErrorCode.ACCOUNT_LOCKED || error.code() == ErrorCode.ACCOUNT_DELETED
                        || error.code() == ErrorCode.EMAIL_NOT_VERIFIED) {
                    return SocketCloseCode.ACCOUNT_RESTRICTED;
                }
                if (error.code() == ErrorCode.UNAUTHORIZED) {
                    return SocketCloseCode.UNAUTHORIZED;
                }
            } catch (JacksonException | IllegalArgumentException ignored) {
                // Ignore unparseable error payload.
            }
        }
        return null;
    }

    private void readLoop(ActiveSocket current, DataInputStream in) {
        SocketCloseCode closeCode = null;
        try {
            while (!closing.get() && activeSocket.get() == current) {
                String frame = SocketFrameCodec.readFrame(in);
                if (frame == null) {
                    break;
                }
                SocketEvent<JsonNode> event;
                try {
                    event = jsonMapper.readValue(frame, EVENT_TYPE);
                } catch (JacksonException | IllegalArgumentException ex) {
                    LOG.log(System.Logger.Level.WARNING, "Failed parsing incoming Socket event: {0}", ex.getMessage());
                    continue;
                }
                if (event.eventType() == SocketEventType.SYSTEM_CLOSE) {
                    closeCode = parseCloseCode(event);
                    break;
                }
                dispatchEvent(event);
            }
        } catch (IOException ex) {
            if (!closing.get()) {
                LOG.log(System.Logger.Level.DEBUG, "Socket read loop terminated: {0}", ex.getMessage());
            }
        } finally {
            current.closeQuietly();
            if (activeSocket.compareAndSet(current, null)) {
                int code = closeCode != null ? closeCode.code() : SocketCloseCode.RESYNC_REQUIRED.code();
                handleClosed(code);
            }
        }
    }

    private SocketCloseCode parseCloseCode(SocketEvent<JsonNode> closeEvent) {
        try {
            SocketClosePayload payload = jsonMapper.treeToValue(closeEvent.payload(), SocketClosePayload.class);
            return SocketCloseCode.fromCode(payload.code());
        } catch (JacksonException | IllegalArgumentException ex) {
            return null;
        }
    }

    private CompletableFuture<Void> sendSingleFrame(String json) {
        ActiveSocket current = activeSocket.get();
        if (closing.get() || current == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Socket is not connected"));
        }
        try {
            return CompletableFuture.runAsync(() -> {
                if (closing.get() || activeSocket.get() != current) {
                    throw new CompletionException(new IllegalStateException("Socket is not connected"));
                }
                try {
                    current.writeFrame(json);
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, writeExecutor);
        } catch (RejectedExecutionException ex) {
            return CompletableFuture.failedFuture(new IllegalStateException("Socket client is closed", ex));
        }
    }

    private void startHeartbeat(int intervalSec) {
        cancelTask(pingTask);
        if (closing.get() || scheduler.isShutdown()) {
            return;
        }
        long interval = Math.max(5L, intervalSec);
        try {
            ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                    () -> sendCommand(SocketEventType.SYSTEM_PING, Map.of()),
                    interval,
                    interval,
                    TimeUnit.SECONDS
            );
            pingTask.set(future);
        } catch (RejectedExecutionException ignored) {
            // Scheduler closed concurrently.
        }
    }

    private void handleClosed(int statusCode) {
        cancelTask(pingTask);
        if (closing.get()) {
            return;
        }
        boolean reconnectable = true;
        try {
            SocketCloseCode closeCode = SocketCloseCode.fromCode(statusCode);
            reconnectable = closeCode.reconnectable();
            if (!reconnectable) {
                nonReconnectableCloseListeners.forEach(listener -> listener.accept(closeCode));
            }
        } catch (IllegalArgumentException ignored) {
            reconnectable = statusCode != SocketCloseCode.NORMAL_CLOSURE.code();
        }
        if (reconnectable && sessionStore.sessionToken().isPresent()) {
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        if (closing.get() || scheduler.isShutdown()) {
            return;
        }
        int index = Math.min(reconnectAttempt.getAndIncrement(), BACKOFF_SECONDS.length - 1);
        long baseMillis = BACKOFF_SECONDS[index] * 1000L;
        long jitterMillis = ThreadLocalRandom.current().nextLong(0L, 500L);
        try {
            ScheduledFuture<?> next = scheduler.schedule(() -> {
                if (!closing.get() && sessionStore.sessionToken().isPresent()) {
                    connect().exceptionally(ex -> {
                        scheduleReconnect();
                        return null;
                    });
                }
            }, baseMillis + jitterMillis, TimeUnit.MILLISECONDS);
            ScheduledFuture<?> previous = reconnectTask.getAndSet(next);
            if (previous != null) {
                previous.cancel(false);
            }
        } catch (RejectedExecutionException ignored) {
            // Client closed concurrently.
        }
    }

    private void dispatchEvent(SocketEvent<JsonNode> event) {
        try {
            if (event.eventType() == SocketEventType.SYSTEM_CONNECTED) {
                SocketConnectedPayload connected = jsonMapper.treeToValue(event.payload(), SocketConnectedPayload.class);
                startHeartbeat(connected.heartbeatIntervalSec());
            }
            eventListeners.forEach(listener -> listener.accept(event));
        } catch (JacksonException | IllegalArgumentException ex) {
            LOG.log(System.Logger.Level.WARNING, "Failed handling Socket event: {0}", ex.getMessage());
        }
    }

    private void cancelScheduledTasks() {
        cancelTask(pingTask);
        cancelTask(reconnectTask);
    }

    private static void cancelTask(AtomicReference<ScheduledFuture<?>> ref) {
        ScheduledFuture<?> task = ref.getAndSet(null);
        if (task != null) {
            task.cancel(false);
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Best-effort cleanup.
            }
        }
    }

    private static final class ActiveSocket {
        private final Socket socket;
        private final DataOutputStream out;
        private final Object writeLock = new Object();

        private ActiveSocket(Socket socket, DataOutputStream out) {
            this.socket = socket;
            this.out = out;
        }

        private void writeFrame(String json) throws IOException {
            synchronized (writeLock) {
                SocketFrameCodec.writeFrame(out, json);
            }
        }

        private void closeQuietly() {
            SocketClient.closeQuietly(socket);
        }
    }
}
