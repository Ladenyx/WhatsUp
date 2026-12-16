package com.chatsystem.user.service;

import com.chatsystem.common.api.*;
import com.chatsystem.user.e2ee.*;
import com.chatsystem.common.dto.e2ee.E2eeModels.Device;
import java.nio.file.Path;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.dto.ai.*;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.dto.group.GroupRequests;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.socket.*;
import com.chatsystem.desktop.client.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Session-scoped REST/socket access. No JavaFX or mock DTOs cross this boundary. */
public final class UserChatService implements AutoCloseable {
    private final ClientSessionStore session;
    private final RestApiClient rest;
    private final SocketClient socket;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Map<UUID, PendingSend> pending = new ConcurrentHashMap<>();
    private final List<Consumer<SocketEvent<JsonNode>>> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean closed;
    private final Path keyRoot;
    private volatile E2eeClientService encryption;

    public UserChatService(ClientConfig config) { this(config, LocalKeyStore.defaultRoot()); }

    public UserChatService(ClientConfig config, Path keyRoot) {
        this(config, new ClientSessionStore(), keyRoot);
    }

    public UserChatService(ClientConfig config, ClientSessionStore session, Path keyRoot) {
        this.session = Objects.requireNonNull(session);
        this.keyRoot = keyRoot;
        rest = new RestApiClient(config, session);
        socket = new SocketClient(config, session);
        socket.addEventListener(this::onEvent);
        socket.addNonReconnectableCloseListener(code -> {
            clearEncryption();
            session.clear();
            failPending(new IllegalStateException("Phiên đã kết thúc."));
            SocketEvent<JsonNode> close = SocketEvent.ephemeral(SocketEventType.SYSTEM_CLOSE, UUID.randomUUID(), null, Instant.now(),
                    mapper.valueToTree(new SocketClosePayload(code.code(), "Phiên đã kết thúc.")));
            listeners.forEach(listener -> listener.accept(close));
        });
    }

    public ClientSessionStore session() { return session; }

    public CompletableFuture<Void> login(String username, String password) {
        var request = new LoginRequest(username,password,SessionScope.USER_CLIENT,session.launchId());
        return rest.postAsync("/api/v1/auth/login",request,LoginResponse.class).thenAccept(response -> {
            if (closed) throw new CancellationException();
            if (response.nextAction()!=AuthNextAction.SESSION_GRANTED)
                throw new IllegalStateException("Tài khoản cần hoàn tất xác thực/đổi mật khẩu trước khi chat.");
            session.updateSession(response.sessionToken(),response.session());
        }).thenCompose(ignored -> initializeSession());
    }

    /** Initialize E2EE for the session granted by the authentication flow, without logging in again. */
    public CompletableFuture<Void> initializeSession() {
        return CompletableFuture.supplyAsync(() -> {
            var store = new LocalKeyStore(keyRoot);
            var identity = store.load(session.sessionInfo().orElseThrow().user().id());
            if (closed) throw new CancellationException();
            session.setDeviceId(identity.device().id());
            encryption = new E2eeClientService(rest, identity, store);
            return identity;
        }).thenCompose(identity -> rest.postAsync("/api/v1/e2ee/devices", identity.device(), Device.class)).thenAccept(ignored -> {});
    }

    public E2eeClientService recovery() {
        return Objects.requireNonNull(encryption, "Chưa khởi tạo khóa thiết bị.");
    }

    public CompletableFuture<Void> connect() {
        return socket.connect();
    }

    private void refreshGroupKeys(String cursor) {
        conversations(cursor).thenAccept(page -> {
            page.items().stream().filter(c -> c.type() == com.chatsystem.common.domain.ConversationType.GROUP)
                    .forEach(c -> prepareGroup(c.id()).exceptionally(error -> false));
            if (page.hasMore()) refreshGroupKeys(page.nextCursor());
        }).exceptionally(error -> null);
    }

    public CompletableFuture<Boolean> prepareGroup(UUID group) { return encryption.prepare(group); }
    public boolean groupReady(UUID group) { return encryption != null && encryption.ready(group); }
    public String messageText(MessageDto message) { return encryption == null ? message.contentPlain() : encryption.text(message); }
    public UserMessageSearch searchMessages(UUID conversation, boolean group, String query, Consumer<UserMessageSearch.Progress> progress) {
        return new UserMessageSearch(this, conversation, group, query, progress);
    }
    public Optional<String> searchableText(MessageDto message) {
        if (message.recalledAt() != null) return Optional.empty();
        return encryption == null ? Optional.ofNullable(message.contentPlain()) : encryption.searchableText(message);
    }
    public CompletableFuture<AiAssistResponse> aiAssist(AiAssistRequest request) {
        return rest.postAsync("/api/v1/ai/assist", request, AiAssistResponse.class).orTimeout(15, TimeUnit.SECONDS);
    }
    public void forgetGroup(UUID group) { if (encryption != null) encryption.forget(group); }
    private CompletableFuture<MessageWindowResponse> decode(MessageWindowResponse window) {
        return encryption == null ? CompletableFuture.completedFuture(window) : encryption.decode(window);
    }
    public void addListener(Consumer<SocketEvent<JsonNode>> listener) { listeners.add(listener); }
    public void removeListener(Consumer<SocketEvent<JsonNode>> listener) { listeners.remove(listener); }

    public CompletableFuture<CursorPage<ConversationSummaryDto>> conversations(String cursor) {
        return rest.getAsync("/api/v1/conversations?limit=50"+query(cursor),new TypeReference<>() {});
    }

    public CompletableFuture<UUID> openDirect(UUID peerId,String username) {
        return rest.postAsync("/api/v1/conversations/direct",new DirectConversationRequest(peerId,username),
                DirectConversationResponse.class).thenApply(DirectConversationResponse::conversationId);
    }

    public CompletableFuture<MessageWindowResponse> history(UUID id,String cursor) {
        return rest.getAsync("/api/v1/conversations/"+id+"/messages?limit=50"+query(cursor),MessageWindowResponse.class).thenCompose(this::decode);
    }

    public CompletableFuture<MessageWindowResponse> aroundMessage(UUID conversation, UUID message) {
        return rest.getAsync("/api/v1/conversations/" + conversation
                + "/messages?limit=50&aroundMessageId=" + message, MessageWindowResponse.class).thenCompose(this::decode);
    }

    public CompletableFuture<MessageWindowResponse> newerHistory(UUID conversation, String cursor) {
        return rest.getAsync("/api/v1/conversations/" + conversation
                + "/messages?limit=50&after=" + encode(cursor), MessageWindowResponse.class).thenCompose(this::decode);
    }

    public CompletableFuture<Void> markDelivered(UUID conversationId, List<UUID> messageIds) {
        return socket.sendCommand(SocketEventType.RECEIPT_DELIVERED,
                Map.of("conversationId", conversationId, "messageIds", messageIds));
    }

    public CompletableFuture<Void> markRead(UUID conversationId, UUID upToMessageId) {
        return socket.sendCommand(SocketEventType.RECEIPT_READ,
                Map.of("conversationId", conversationId, "upToMessageId", upToMessageId));
    }

    public CompletableFuture<MessageReactionEventDto> toggleReaction(UUID conversationId, UUID messageId, String emoji) {
        return rest.postAsync("/api/v1/conversations/" + conversationId + "/messages/" + messageId + "/reaction",
                new ToggleReactionRequest(emoji), MessageReactionEventDto.class);
    }

    public CompletableFuture<JsonNode> deleteForSelf(UUID conversation, List<UUID> messageIds) {
        return rest.postAsync("/api/v1/conversations/" + conversation + "/messages/delete-for-self",
                new DeleteMessagesForSelfRequest(messageIds), JsonNode.class).thenApply(result -> {
                    var current = encryption;
                    if (current != null) current.forgetMessages(conversation, messageIds);
                    return result;
                });
    }

    public CompletableFuture<Void> clearHistory(UUID conversation, UUID throughMessageId) {
        return rest.deleteAsync("/api/v1/conversations/" + conversation + "/history?throughMessageId=" + throughMessageId)
                .thenRun(() -> {
                    var current = encryption;
                    if (current != null) current.clearPlaintext(conversation);
                });
    }

    public CompletableFuture<CursorPage<MessageSearchHitDto>> search(UUID conversation, String text, String cursor) {
        String path = conversation == null ? "/api/v1/messages/search"
                : "/api/v1/conversations/" + conversation + "/messages/search";
        return rest.getAsync(path + "?limit=50&q=" + encode(text)
                + (cursor == null ? "" : "&before=" + encode(cursor)), new TypeReference<>() {});
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    public CompletableFuture<GroupDetailDto> createGroup(UUID id, String name, List<UUID> members) {
        return rest.postAsync("/api/v1/groups", new GroupRequests.Create(id, name, members), GroupDetailDto.class)
                .thenCompose(group -> prepareGroup(group.id()).thenApply(ready -> group));
    }

    public CompletableFuture<GroupDetailDto> groupDetail(UUID group) {
        return rest.getAsync("/api/v1/groups/" + group, GroupDetailDto.class);
    }

    public CompletableFuture<List<GroupDetailDto.Candidate>> groupCandidates(UUID group) {
        return rest.getAsync("/api/v1/groups/candidates" + (group == null ? "" : "?groupId=" + group), new TypeReference<>() {});
    }

    public CompletableFuture<GroupDetailDto> renameGroup(UUID group, String name) {
        return rest.patchAsync("/api/v1/groups/" + group, new GroupRequests.Rename(name), GroupDetailDto.class);
    }

    public CompletableFuture<GroupDetailDto> addGroupMembers(UUID group, List<UUID> members) {
        return encryption.rotation(group, members, null).thenCompose(rotation ->
                rest.postAsync("/api/v1/groups/" + group + "/members", new GroupRequests.Members(members, rotation), GroupDetailDto.class))
                .thenCompose(detail -> prepareGroup(group).thenApply(ready -> detail));
    }

    public CompletableFuture<GroupDetailDto> grantGroupAdmin(UUID group, UUID user) {
        return rest.patchAsync("/api/v1/groups/" + group + "/members/" + user + "/role",
                new GroupRequests.Role(GroupMemberRole.ADMIN), GroupDetailDto.class);
    }

    public CompletableFuture<Void> removeGroupMember(UUID group, UUID user) {
        return encryption.rotation(group, List.of(), user).thenCompose(rotation ->
                rest.deleteAsync("/api/v1/groups/" + group + "/members/" + user, rotation))
                .thenCompose(ignored -> prepareGroup(group)).thenAccept(ready -> {});
    }

    public CompletableFuture<MessageDto> sendGroup(SendMessageRequest draft) {
        return encryption.encrypt(draft).thenCompose(this::send).whenComplete((message, error) -> {
            Throwable cause = error;
            while (cause instanceof CompletionException && cause.getCause() != null) cause = cause.getCause();
            if (error == null || cause instanceof ApiClientException api && api.apiError().map(value -> value.code() == ErrorCode.E2EE_EPOCH_STALE).orElse(false)) encryption.forgetOutgoing(draft.messageId());
        });
    }

    public void sendTyping(UUID conversationId, boolean typing) {
        if (closed || !session.isAuthenticated() || conversationId == null) return;
        socket.sendCommand(SocketEventType.TYPING_UPDATE, new SocketTypingUpdatePayload(conversationId, typing))
                .exceptionally(ignored -> null);
    }

    public CompletableFuture<MessageDto> send(SendMessageRequest request) {
        var future = new CompletableFuture<MessageDto>();
        var entry = new PendingSend(request,future);
        if (pending.putIfAbsent(request.messageId(),entry)!=null)
            return CompletableFuture.failedFuture(new IllegalStateException("Tin đang chờ xác nhận."));
        future.orTimeout(12,TimeUnit.SECONDS).whenComplete((value,error) -> pending.remove(request.messageId(),entry));
        socket.sendCommand(SocketEventType.MESSAGE_SEND,request.messageId(),request).whenComplete((value,error) -> {
            if (error!=null) future.completeExceptionally(error);
        });
        return future;
    }

    private void onEvent(SocketEvent<JsonNode> event) {
        if (closed) return;
        var item=event.requestId()==null ? null : pending.get(event.requestId());
        if (item!=null && event.eventType()==SocketEventType.MESSAGE_ACK) {
            var ack=mapper.treeToValue(event.payload(),SendMessageAckDto.class);
            var request=item.request();
            item.future().complete(new MessageDto(ack.messageId(),ack.conversationId(),
                    session.sessionInfo().orElseThrow().user().id(),ack.createdAt(),request.contentPlain(),request.contentCipher(),request.cryptoMetadata(),
                    null,MessageDeliveryState.STORED));
        }
        if (item!=null && event.eventType()==SocketEventType.SYSTEM_ERROR) {
            ApiError error=mapper.treeToValue(event.payload(),ApiError.class);
            item.future().completeExceptionally(new ApiClientException(error,error.status()));
        }
        if (event.eventType()==SocketEventType.SESSION_REVOKED) {
            clearEncryption();
            session.clear();
            failPending(new IllegalStateException("Phiên đăng nhập đã bị thu hồi."));
        }
        var type = event.eventType();
        if (type == SocketEventType.MESSAGE_CREATED) {
            var message = mapper.treeToValue(event.payload(), MessageDto.class);
            session.sessionInfo().filter(info -> !info.user().id().equals(message.senderUserId()))
                    .ifPresent(info -> markDelivered(message.conversationId(), List.of(message.id())));
        }
        if (type == SocketEventType.SYSTEM_CONNECTED && encryption != null && session.isAuthenticated()) refreshGroupKeys(null);
        if (encryption != null && type == SocketEventType.MESSAGE_DELETED_FOR_SELF) {
            var ids = new ArrayList<UUID>();
            event.payload().path("messageIds").forEach(id -> ids.add(UUID.fromString(id.asText())));
            encryption.forgetMessages(UUID.fromString(event.payload().path("conversationId").asText()), ids);
        }
        if (type == SocketEventType.E2EE_DEVICE_REVOKED && session.deviceId()
                .map(id -> id.toString().equals(event.payload().path("deviceId").asText())).orElse(false)) {
            clearEncryption();
        }
        if (encryption != null && type == SocketEventType.CONVERSATION_CLEARED)
            encryption.clearPlaintext(UUID.fromString(event.payload().path("conversationId").asText()));
        if (encryption != null && (type == SocketEventType.E2EE_KEYS_REQUESTED
                || type == SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE || type == SocketEventType.GROUP_CREATED
                || type == SocketEventType.GROUP_MEMBERS_CHANGED || type == SocketEventType.GROUP_ROLE_UPDATED)) {
            var id = event.payload().path("conversationId").asText();
            if (!id.isBlank()) prepareGroup(UUID.fromString(id)).whenComplete((ready, error) -> {
                if (!closed) listeners.forEach(listener -> listener.accept(event));
            });
        } else listeners.forEach(listener -> listener.accept(event));
    }

    private void clearEncryption() {
        var current = encryption;
        if (current != null) current.close();
    }

    public void logout() {
        // Build the authenticated request before clearing the session locally.
        if (session.isAuthenticated()) rest.postEmptyAsync("/api/v1/auth/logout",Map.of());
        close();
    }

    @Override public void close() {
        closed=true;
        clearEncryption();
        socket.close();
        session.clear();
        failPending(new CancellationException("Session closed"));
        listeners.clear();
    }

    private void failPending(Throwable error) { pending.values().forEach(item -> item.future().completeExceptionally(error)); }
    private static String query(String cursor) {
        return cursor==null ? "" : "&cursor="+URLEncoder.encode(cursor,StandardCharsets.UTF_8);
    }
    private record PendingSend(SendMessageRequest request,CompletableFuture<MessageDto> future) {}
}
