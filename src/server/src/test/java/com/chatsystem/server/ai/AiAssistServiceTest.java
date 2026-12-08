package com.chatsystem.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AiAssistMode;
import com.chatsystem.common.dto.ai.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.config.ChatServerProperties;
import com.chatsystem.server.messaging.ConversationRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AiAssistServiceTest {
    private final UUID user = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final ConversationRepository repository = mock(ConversationRepository.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer provider;
    private ExecutorService executor;
    private AiAssistService service;
    private volatile JsonNode received;
    private volatile int status = 200;
    private volatile String body;
    private volatile long delay;

    @BeforeEach
    void startProvider() throws Exception {
        body = json.writeValueAsString(Map.of("choices", List.of(Map.of(
                "message", Map.of("content", json.writeValueAsString(Map.of(
                        "suggestions", List.of("Một", "Hai", "Ba"))))))));
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        provider.setExecutor(executor);
        provider.createContext("/v1/chat/completions", exchange -> {
            requests.incrementAndGet();
            received = json.readTree(exchange.getRequestBody());
            try {
                if (delay > 0) Thread.sleep(delay);
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally { exchange.close(); }
        });
        provider.start();
        when(repository.requireDirectPeer(conversation, user)).thenReturn(peer);
        service = service("test-key", 1);
    }

    @AfterEach
    void stopProvider() {
        if (provider != null) provider.stop(0);
        if (executor != null) executor.shutdownNow();
    }

    private AiAssistService service(String key, int timeout) {
        var llm = new ChatServerProperties.LlmProperties(
                "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1",
                "muse-spark-1.3-contributor", key, timeout);
        return new AiAssistService(new ChatServerProperties(null, null, llm), repository);
    }

    private AiAssistRequest request(AiAssistMode mode) {
        return new AiAssistRequest(conversation, mode, mode == AiAssistMode.REFINE ? "nháp" : "",
                List.of(new AiAssistContextMessageDto("Bạn", Instant.now(), "Chào bạn")));
    }

    @ParameterizedTest
    @EnumSource(AiAssistMode.class)
    void eachModeReturnsThreeOptionsUsingStructuredOutput(AiAssistMode mode) {
        var result = service.assist(user, request(mode));
        assertEquals(mode, result.mode());
        assertEquals(List.of("Một", "Hai", "Ba"), result.suggestions());
        assertEquals("muse-spark-1.3-contributor", received.path("model").asString());
        assertEquals("json_schema", received.path("response_format").path("type").asString());
        assertEquals("minimal", received.path("reasoning_effort").asString());
        assertTrue(received.path("messages").toString().contains("Chào bạn"));
        assertEquals(1, requests.get());
    }

    @Test
    void blockedDirectAndRemovedGroupMemberNeverReachProvider() {
        when(repository.isBlocked(user, peer)).thenReturn(true);
        assertEquals(ErrorCode.BLOCKED_BY_RELATIONSHIP,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        when(repository.isGroup(conversation)).thenReturn(true);
        assertEquals(ErrorCode.NOT_CONVERSATION_MEMBER,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        assertEquals(0, requests.get());
        when(repository.isCurrentGroupMember(conversation, user)).thenReturn(true);
        assertEquals(3, service.assist(user, request(AiAssistMode.RECOMMEND)).suggestions().size());
    }

    @Test
    void permissionsAreCheckedAgainBeforeReturningOptions() {
        when(repository.isBlocked(user, peer)).thenReturn(false, true);
        assertEquals(ErrorCode.BLOCKED_BY_RELATIONSHIP,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        assertEquals(1, requests.get());
    }

    @Test
    void missingKeyAndInvalidContextDoNotCallProvider() {
        assertEquals(ErrorCode.SERVICE_UNAVAILABLE,
                assertThrows(ApiException.class, () -> service("", 1).assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(ApiException.class, () -> service.assist(user,
                        new AiAssistRequest(conversation, AiAssistMode.RECOMMEND, "", List.of()))).getErrorCode());
        assertThrows(IllegalArgumentException.class,
                () -> new AiAssistRequest(conversation, AiAssistMode.REFINE, " ", List.of()));
        assertEquals(0, requests.get());
    }

    @Test
    void malformedProviderJsonAndRateLimitAreReportedWithoutRetrying() {
        body = "invalid JSON";
        assertEquals(ErrorCode.AI_PROVIDER_ERROR,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        status = 429;
        assertEquals(ErrorCode.RATE_LIMITED,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.RECOMMEND))).getErrorCode());
        assertEquals(2, requests.get());
    }

    @Test
    void providerTimeoutIsReportedWithoutRetrying() {
        delay = 1500;
        assertEquals(ErrorCode.AI_PROVIDER_TIMEOUT,
                assertThrows(ApiException.class, () -> service.assist(user, request(AiAssistMode.REFINE))).getErrorCode());
        assertEquals(1, requests.get());
    }
}
