package com.chatsystem.user.service;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.client.ClientSessionStore;
import com.chatsystem.desktop.client.RestApiClient;
import com.chatsystem.desktop.client.SocketClient;
import com.chatsystem.desktop.navigation.View;
import com.chatsystem.desktop.navigation.ViewNavigator;
import com.chatsystem.user.UserApplication;
import com.chatsystem.user.UserViews;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.stage.WindowEvent;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** Window/session-scoped REST and presence client, independent of the cached Contacts view. */
public final class UserRelationshipService implements AutoCloseable {
    private static final Object KEY = UserRelationshipService.class;
    private static final String API = "/api/v1";
    private final RestApiClient rest;
    private final SocketClient socket;
    private final ClientSessionStore sessions;
    private final UUID sessionId;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final Map<UUID, PresenceStatus> presence = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "relationship-session"); t.setDaemon(true); return t;
    });
    private volatile boolean closed;
    private volatile boolean presenceKnown;
    private volatile long lastFrame = System.nanoTime();
    private Runnable cleanup = () -> {};

    public UserRelationshipService(ClientConfig config, ClientSessionStore sessions) {
        this.sessions = sessions;
        this.sessionId = sessions.sessionInfo().orElseThrow().sessionId();
        rest = new RestApiClient(config, sessions);
        socket = new SocketClient(config, sessions);
        socket.addEventListener(this::event);
        timer.scheduleAtFixedRate(() -> {
            if (!sessionId.equals(sessions.sessionInfo().map(s -> s.sessionId()).orElse(null))) { close(); return; }
            if (presenceKnown && System.nanoTime() - lastFrame > TimeUnit.SECONDS.toNanos(40)) {
                markPresenceUnknown();
            }
        }, 2, 2, TimeUnit.SECONDS);
    }

    /** Composes existing helpers without changing UserApplication or auth/session wiring. FX thread only. */
    public static UserRelationshipService forWindow(ViewNavigator navigator) {
        var auth = UserApplication.getAuthService(navigator).orElseThrow();
        UUID current = auth.sessionStore().sessionInfo().orElseThrow().sessionId();
        var previous = (UserRelationshipService) navigator.getRoot().getProperties().get(KEY);
        if (previous != null && !previous.closed && previous.sessionId.equals(current)) return previous;
        if (previous != null) previous.close();
        var service = new UserRelationshipService(ClientConfig.fromSystemPropertiesOrDefaults(), auth.sessionStore());
        navigator.getRoot().getProperties().put(KEY, service);
        ChangeListener<View> route = (observable, old, next) -> {
            if (UserViews.isAuthView(next)) service.close();
        };
        navigator.currentViewProperty().addListener(route);
        var window = navigator.getRoot().getScene() == null ? null : navigator.getRoot().getScene().getWindow();
        EventHandler<WindowEvent> hidden = event -> service.close();
        if (window != null) window.addEventHandler(WindowEvent.WINDOW_HIDDEN, hidden);
        service.cleanup = () -> Platform.runLater(() -> {
            navigator.currentViewProperty().removeListener(route);
            if (window != null) window.removeEventHandler(WindowEvent.WINDOW_HIDDEN, hidden);
        });
        service.socket.addNonReconnectableCloseListener(code -> Platform.runLater(() -> {
            if (service.sessionId.equals(auth.sessionStore().sessionInfo().map(s -> s.sessionId()).orElse(null))) {
                auth.sessionStore().clear();
                navigator.reset(UserViews.SIGN_IN);
            }
            service.close();
        }));
        service.connect();
        return service;
    }

    private void connect() {
        if (closed) return;
        try {
            socket.connect().whenComplete((ignored, failure) -> {
                if (failure != null && !closed) {
                    markPresenceUnknown();
                    if (!timer.isShutdown()) timer.schedule(this::connect, 3, TimeUnit.SECONDS);
                }
            });
        } catch (IllegalStateException ignored) { close(); }
    }

    public boolean presenceKnown() { return presenceKnown; }
    public Object sessionMarker() { return sessions.sessionInfo().map(s -> s.sessionId()).orElse(null); }

    public AutoCloseable subscribe(Runnable listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    public CompletableFuture<List<ContactItem>> load(String tab, String query) {
        var friends = rest.getAsync(API + "/friends", new TypeReference<List<FriendDto>>() {});
        var online = tab.equals("ONLINE")
                ? rest.getAsync(API + "/friends/online", new TypeReference<List<FriendDto>>() {})
                : CompletableFuture.completedFuture(List.<FriendDto>of());
        var blocked = rest.getAsync(API + "/blocks", new TypeReference<List<BlockedUserDto>>() {});
        var incoming = rest.getAsync(API + "/friend-requests", new TypeReference<List<FriendRequestDto>>() {});
        var search = tab.equals("SEARCH") && !query.isBlank() && !query.equals("@")
                ? rest.getAsync(API + "/users/search?query=" + URLEncoder.encode(query, StandardCharsets.UTF_8),
                        new TypeReference<List<UserSearchResultDto>>() {})
                : CompletableFuture.completedFuture(List.<UserSearchResultDto>of());
        return CompletableFuture.allOf(friends, online, incoming, search, blocked).thenApply(ignored -> {
            Map<String, ContactItem> rows = new LinkedHashMap<>();
            var onlineIds = online.join().stream().map(FriendDto::userId).collect(java.util.stream.Collectors.toSet());
            for (FriendDto f : friends.join()) {
                var value = tab.equals("ONLINE") ? new FriendDto(f.userId(), f.username(), f.fullName(),
                        onlineIds.contains(f.userId()) ? PresenceStatus.ONLINE : PresenceStatus.OFFLINE) : f;
                var item = friend(value);
                rows.put(item.id(), item);
            }
            incoming.join().stream().map(ContactItem::incoming).forEach(item -> rows.put(item.id(), item));
            search.join().stream().map(ContactItem::search).forEach(item -> {
                if (item.relationship() != ContactItem.Relationship.FRIEND || !rows.containsKey(item.id())) rows.put(item.id(), item);
            });
            blocked.join().stream().map(ContactItem::blocked).forEach(item -> rows.put(item.id(), item));
            return List.copyOf(rows.values());
        });
    }

    public CompletableFuture<FriendRequestDto> send(UUID recipient, UUID requestId) {
        return rest.postAsync(API + "/friend-requests", new SendFriendRequestRequest(requestId, recipient), FriendRequestDto.class);
    }

    public CompletableFuture<FriendRequestDto> resolve(UUID requestId, boolean accept) {
        return rest.postAsync(API + "/friend-requests/" + requestId + (accept ? "/accept" : "/decline"), null, FriendRequestDto.class);
    }

    public CompletableFuture<FriendRequestDto> cancel(UUID requestId) {
        return rest.postAsync(API + "/friend-requests/" + requestId + "/cancel", null, FriendRequestDto.class);
    }

    public CompletableFuture<Void> unfriend(UUID userId) {
        return rest.deleteAsync(API + "/friends/" + userId);
    }

    public CompletableFuture<BlockedUserDto> block(UUID userId) {
        return rest.postAsync(API + "/blocks", new BlockedUserDto.BlockRequest(userId), BlockedUserDto.class);
    }

    public CompletableFuture<Void> unblock(UUID userId) {
        return rest.deleteAsync(API + "/blocks/" + userId);
    }

    private ContactItem friend(FriendDto row) {
        var status = presenceKnown ? presence.getOrDefault(row.userId(), row.presence()) : null;
        return new ContactItem(row.userId().toString(), row.username(), row.fullName(), status, ContactItem.Relationship.FRIEND, null);
    }

    public void markPresenceUnknown() {
        boolean wasKnown = presenceKnown;
        presenceKnown = false;
        presence.clear();
        if (wasKnown) notifyListeners();
    }

    private void event(SocketEvent<JsonNode> event) {
        lastFrame = System.nanoTime();
        if (event.eventType() == SocketEventType.SYSTEM_PONG && !presenceKnown) {
            presenceKnown = true;
            notifyListeners();
        } else if (event.eventType() == SocketEventType.PRESENCE_SNAPSHOT) {
            presence.clear();
            for (JsonNode id : event.payload().path("onlineUserIds")) {
                presence.put(UUID.fromString(id.asString()), PresenceStatus.ONLINE);
            }
            presenceKnown = true;
            notifyListeners();
        } else if (event.eventType() == SocketEventType.PRESENCE_CHANGED) {
            presence.put(UUID.fromString(event.payload().path("userId").asString()),
                    PresenceStatus.valueOf(event.payload().path("status").asString()));
            presenceKnown = true;
            notifyListeners();
        } else if (event.type().startsWith("friend") || event.eventType() == SocketEventType.BLOCK_UPDATED) {
            presence.clear(); // Changed eligibility invalidates old per-user overrides; REST supplies current presence.
            notifyListeners();
        }
    }

    private void notifyListeners() { listeners.forEach(Runnable::run); }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        socket.close();
        presence.clear();
        presenceKnown = false;
        timer.shutdownNow();
        listeners.clear();
        cleanup.run();
    }
}
