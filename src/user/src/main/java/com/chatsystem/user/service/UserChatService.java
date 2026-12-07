package com.chatsystem.user.service;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.auth.*;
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
    private final ClientSessionStore session = new ClientSessionStore();
    private final RestApiClient rest;
    private final SocketClient socket;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Map<UUID, PendingSend> pending = new ConcurrentHashMap<>();
    private final List<Consumer<SocketEvent<JsonNode>>> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    public UserChatService(ClientConfig config) {
        rest = new RestApiClient(config, session);
        socket = new SocketClient(config, session);
        socket.addEventListener(this::onEvent);
        socket.addNonReconnectableCloseListener(code -> {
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
        });
    }

    public CompletableFuture<Void> connect() { return socket.connect(); }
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
        return rest.getAsync("/api/v1/conversations/"+id+"/messages?limit=50"+query(cursor),MessageWindowResponse.class);
    }

    public CompletableFuture<MessageWindowResponse> aroundMessage(UUID conversation, UUID message) {
        return rest.getAsync("/api/v1/conversations/" + conversation
                + "/messages?limit=50&aroundMessageId=" + message, MessageWindowResponse.class);
    }

    public CompletableFuture<MessageWindowResponse> newerHistory(UUID conversation, String cursor) {
        return rest.getAsync("/api/v1/conversations/" + conversation
                + "/messages?limit=50&after=" + encode(cursor), MessageWindowResponse.class);
    }

    public CompletableFuture<JsonNode> deleteForSelf(UUID conversation, List<UUID> messageIds) {
        return rest.postAsync("/api/v1/conversations/" + conversation + "/messages/delete-for-self",
                new DeleteMessagesForSelfRequest(messageIds), JsonNode.class);
    }

    public CompletableFuture<Void> clearHistory(UUID conversation, UUID throughMessageId) {
        return rest.deleteAsync("/api/v1/conversations/" + conversation + "/history?throughMessageId=" + throughMessageId);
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
        return rest.postAsync("/api/v1/groups", new GroupRequests.Create(id, name, members), GroupDetailDto.class);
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
        return rest.postAsync("/api/v1/groups/" + group + "/members", new GroupRequests.Members(members), GroupDetailDto.class);
    }

    public CompletableFuture<GroupDetailDto> grantGroupAdmin(UUID group, UUID user) {
        return rest.patchAsync("/api/v1/groups/" + group + "/members/" + user + "/role",
                new GroupRequests.Role(GroupMemberRole.ADMIN), GroupDetailDto.class);
    }

    public CompletableFuture<Void> removeGroupMember(UUID group, UUID user) {
        return rest.deleteAsync("/api/v1/groups/" + group + "/members/" + user);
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
                    session.sessionInfo().orElseThrow().user().id(),ack.createdAt(),request.contentPlain(),null,null,
                    null,MessageDeliveryState.STORED));
        }
        if (item!=null && event.eventType()==SocketEventType.SYSTEM_ERROR) {
            ApiError error=mapper.treeToValue(event.payload(),ApiError.class);
            item.future().completeExceptionally(new ApiClientException(error,error.status()));
        }
        if (event.eventType()==SocketEventType.SESSION_REVOKED) {
            session.clear();
            failPending(new IllegalStateException("Phiên đăng nhập đã bị thu hồi."));
        }
        listeners.forEach(listener -> listener.accept(event));
    }

    public void logout() {
        // Build the authenticated request before clearing the session locally.
        if (session.isAuthenticated()) rest.postEmptyAsync("/api/v1/auth/logout",Map.of());
        close();
    }

    @Override public void close() {
        closed=true;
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
