package com.chatsystem.server.socket;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.FieldError;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.common.socket.SocketAuthPayload;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketConnectedPayload;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketFrameCodec;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionAuthenticator;
import com.chatsystem.server.config.ChatServerProperties;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Plain TCP {@link ServerSocket} listener handling Raw-JSON frames across {@code USER_CLIENT} and {@code ADMIN_APP}. */
@Component
public class ChatSocketServer implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(ChatSocketServer.class);
    private static final String SOCKET_ERROR_PATH = "/socket";
    private static final TypeReference<SocketCommand<JsonNode>> COMMAND_TYPE = new TypeReference<>() {
    };

    private final ChatServerProperties properties;
    private final SocketSessionRegistry sessionRegistry;
    private final SessionAuthenticator authenticator;
    private final PresenceService presenceService;
    private final UserEventLog userEventLog;
    private final SocketEventDispatcher dispatcher;
    private final Map<SocketEventType, SocketCommandHandler> handlers;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ServerSocket serverSocket;
    private volatile int boundPort = -1;
    private volatile ExecutorService clientExecutor;
    private volatile Thread acceptThread;

    public ChatSocketServer(
            ChatServerProperties properties,
            SocketSessionRegistry sessionRegistry,
            SessionAuthenticator authenticator,
            PresenceService presenceService,
            UserEventLog userEventLog,
            SocketEventDispatcher dispatcher,
            List<SocketCommandHandler> commandHandlers,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry");
        this.authenticator = Objects.requireNonNull(authenticator, "authenticator");
        this.presenceService = Objects.requireNonNull(presenceService, "presenceService");
        this.userEventLog = Objects.requireNonNull(userEventLog, "userEventLog");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.handlers = new EnumMap<>(SocketEventType.class);
        for (SocketCommandHandler handler : Objects.requireNonNull(commandHandlers, "commandHandlers")) {
            this.handlers.put(handler.commandType(), handler);
        }
    }

    public int boundPort() {
        return boundPort;
    }

    @Override
    public synchronized void start() {
        if (running.get()) {
            return;
        }
        ChatServerProperties.SocketProperties socketProps = properties.socket();
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(socketProps.host(), socketProps.port()));
            this.serverSocket = ss;
            this.boundPort = ss.getLocalPort();
            this.clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
            this.running.set(true);

            Thread thread = new Thread(() -> acceptLoop(ss), "chatsystem-socket-accept");
            thread.setDaemon(true);
            this.acceptThread = thread;
            thread.start();
            LOG.info("TCP Socket server listening on {}:{}", socketProps.host(), boundPort);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Failed starting TCP Socket server on " + socketProps.host() + ":" + socketProps.port(),
                    ex
            );
        }
    }

    @Override
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ex) {
                LOG.debug("Error closing ServerSocket: {}", ex.getMessage());
            }
        }
        for (SocketConnection connection : sessionRegistry.allConnections()) {
            connection.close(SocketCloseCode.NORMAL_CLOSURE, "Server shutting down");
        }
        ExecutorService executor = this.clientExecutor;
        this.clientExecutor = null;
        if (executor != null) {
            executor.shutdownNow();
        }
        Thread thread = this.acceptThread;
        this.acceptThread = null;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void acceptLoop(ServerSocket ss) {
        while (running.get() && !ss.isClosed()) {
            try {
                Socket client = ss.accept();
                ExecutorService executor = this.clientExecutor;
                if (executor == null || executor.isShutdown()) {
                    closeSocketQuietly(client);
                    break;
                }
                executor.execute(() -> handleClient(client));
            } catch (IOException ex) {
                if (running.get() && !ss.isClosed()) {
                    LOG.warn("Accept error on TCP Socket server: {}", ex.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        TcpSocketTransport transport = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(properties.socket().authTimeoutSec() * 1000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            transport = new TcpSocketTransport(socket, out);

            AuthOutcome auth = authenticateHandshake(in, transport);
            if (auth == null) {
                closeTransportQuietly(transport);
                return;
            }
            socket.setSoTimeout(0);

            SocketConnection connection = sessionRegistry.register(transport, auth.session());
            try {
                runAuthenticatedSession(connection, auth.requestId(), in);
            } finally {
                SocketConnection removed = sessionRegistry.unregister(connection.connectionId());
                if (removed != null) {
                    presenceService.onDisconnected(removed);
                }
                closeTransportQuietly(transport);
            }
        } catch (IOException ex) {
            LOG.debug("Socket I/O ended for client: {}", ex.getMessage());
            if (transport != null) {
                closeTransportQuietly(transport);
            } else {
                closeSocketQuietly(socket);
            }
        }
    }

    private AuthOutcome authenticateHandshake(DataInputStream in, TcpSocketTransport transport) {
        UUID requestId = null;
        try {
            String firstFrame = SocketFrameCodec.readFrame(in);
            if (firstFrame == null) {
                return null;
            }
            SocketCommand<JsonNode> command = objectMapper.readValue(firstFrame, COMMAND_TYPE);
            requestId = command.requestId();
            if (command.eventType() != SocketEventType.SYSTEM_AUTH) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "Khung đầu tiên phải là system.auth.");
            }
            SocketAuthPayload authPayload = objectMapper.treeToValue(command.payload(), SocketAuthPayload.class);
            AuthenticatedSession session = authenticator.authenticate(authPayload.token(), authPayload.deviceId());
            return new AuthOutcome(requestId, session);
        } catch (SocketTimeoutException ex) {
            sendRawErrorAndClose(
                    transport,
                    requestId,
                    ErrorCode.UNAUTHORIZED,
                    "Hết thời gian xác thực Socket.",
                    List.of(),
                    SocketCloseCode.UNAUTHORIZED
            );
            return null;
        } catch (ApiException ex) {
            SocketCloseCode closeCode = switch (ex.getErrorCode()) {
                case ACCOUNT_LOCKED, ACCOUNT_DELETED, EMAIL_NOT_VERIFIED -> SocketCloseCode.ACCOUNT_RESTRICTED;
                default -> SocketCloseCode.UNAUTHORIZED;
            };
            sendRawErrorAndClose(transport, requestId, ex.getErrorCode(), ex.getMessage(), ex.getDetails(), closeCode);
            return null;
        } catch (JacksonException | IllegalArgumentException ex) {
            sendRawErrorAndClose(
                    transport,
                    requestId,
                    ErrorCode.VALIDATION_ERROR,
                    "Khung xác thực Socket không hợp lệ.",
                    List.of(),
                    SocketCloseCode.UNAUTHORIZED
            );
            return null;
        } catch (IOException ex) {
            LOG.debug("Socket handshake read failed: {}", ex.getMessage());
            return null;
        }
    }

    private void runAuthenticatedSession(SocketConnection connection, UUID authRequestId, DataInputStream in)
            throws IOException {
        AuthenticatedSession session = connection.session();
        long latestSeq = userEventLog.latestSeq(session.userId());
        SocketEvent<SocketConnectedPayload> connected = SocketEvent.ephemeral(
                SocketEventType.SYSTEM_CONNECTED,
                UUID.randomUUID(),
                authRequestId,
                clock.instant(),
                new SocketConnectedPayload(
                        session.sessionId(),
                        session.userId(),
                        session.scope(),
                        latestSeq,
                        clock.instant(),
                        properties.socket().heartbeatIntervalSec()
                )
        );
        dispatcher.sendDirect(connection, connected);
        presenceService.onConnected(connection);

        while (running.get() && connection.isOpen()) {
            String frame = SocketFrameCodec.readFrame(in);
            if (frame == null) {
                break;
            }
            connection.touch(clock.instant());
            if (!authenticator.isSessionStillActive(connection.session().sessionId())) {
                sessionRegistry.revokeConnection(
                        connection,
                        SessionRevocationReason.LOGOUT,
                        "Phiên đăng nhập không còn hiệu lực."
                );
                break;
            }
            handleCommandFrame(connection, frame);
        }
    }

    private void handleCommandFrame(SocketConnection connection, String frame) {
        UUID requestId = null;
        try {
            SocketCommand<JsonNode> command = objectMapper.readValue(frame, COMMAND_TYPE);
            requestId = command.requestId();
            if (command.eventType() == SocketEventType.SYSTEM_AUTH) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Phiên Socket đã được xác thực.");
            }
            SocketCommandHandler handler = handlers.get(command.eventType());
            if (handler == null) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Lệnh Socket chưa được hỗ trợ: " + command.type());
            }
            if (!handler.supportsScope(connection.session().scope())) {
                throw new ApiException(
                        ErrorCode.SESSION_SCOPE_MISMATCH,
                        "Phạm vi phiên hiện tại không được phép thực hiện lệnh " + command.type() + "."
                );
            }
            handler.handle(connection, command, dispatcher);
        } catch (ApiException ex) {
            sendError(connection, requestId, ex.getErrorCode(), ex.getMessage(), ex.getDetails());
        } catch (JacksonException | IllegalArgumentException ex) {
            sendError(connection, requestId, ErrorCode.VALIDATION_ERROR, "Khung lệnh Socket không hợp lệ.", List.of());
        } catch (Exception ex) {
            sendError(connection, requestId, ErrorCode.INTERNAL_ERROR, "Lỗi xử lý lệnh Socket.", List.of());
        }
    }

    private void sendError(
            SocketConnection connection,
            UUID requestId,
            ErrorCode errorCode,
            String message,
            List<FieldError> details
    ) {
        dispatcher.sendDirect(connection, buildErrorEvent(requestId, errorCode, message, details));
    }

    private void sendRawErrorAndClose(
            TcpSocketTransport transport,
            UUID requestId,
            ErrorCode errorCode,
            String message,
            List<FieldError> details,
            SocketCloseCode closeCode
    ) {
        try {
            String json = objectMapper.writeValueAsString(buildErrorEvent(requestId, errorCode, message, details));
            transport.sendFrame(json);
        } catch (IOException | JacksonException | IllegalStateException ex) {
            LOG.debug("Failed sending raw handshake error: {}", ex.getMessage());
        }
        SocketConnection.closeRaw(transport, closeCode, message, objectMapper, clock);
    }

    private SocketEvent<ApiError> buildErrorEvent(
            UUID requestId,
            ErrorCode errorCode,
            String message,
            List<FieldError> details
    ) {
        String requestIdStr = requestId != null ? requestId.toString() : UUID.randomUUID().toString();
        ApiError error = ApiError.of(
                errorCode,
                message,
                clock.instant(),
                SOCKET_ERROR_PATH,
                requestIdStr,
                details
        );
        return SocketEvent.ephemeral(
                SocketEventType.SYSTEM_ERROR,
                UUID.randomUUID(),
                requestId,
                clock.instant(),
                error
        );
    }

    private static void closeTransportQuietly(TcpSocketTransport transport) {
        try {
            transport.close();
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }

    private static void closeSocketQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }

    private record AuthOutcome(UUID requestId, AuthenticatedSession session) {
    }
}
