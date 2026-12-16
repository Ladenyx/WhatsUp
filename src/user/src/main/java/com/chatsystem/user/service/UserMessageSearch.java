package com.chatsystem.user.service;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.dto.messaging.MessageSearchHitDto;
import com.chatsystem.desktop.client.ApiClientException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One cancellable search snapshot. Encrypted content is matched only in the authenticated client's RAM. */
public final class UserMessageSearch implements AutoCloseable {
    public record Progress(int scannedMessages, int unavailableGroups) {}
    public record Result(CursorPage<MessageSearchHitDto> page, int scannedMessages, int unavailableGroups, int unreadableMessages) {}
    private record Snapshot(List<MessageSearchHitDto> hits, int scanned, int unavailableGroups, int unreadableMessages) {}
    private final UserChatService service;
    private final UUID scope;
    private final boolean groupScope;
    private final String query;
    private final Consumer<Progress> progress;
    private final Object sessionMarker;
    private final Map<UUID, ConversationSummaryDto> conversations = new ConcurrentHashMap<>();
    private volatile boolean cancelled;
    private volatile CompletableFuture<?> request;
    private CompletableFuture<Snapshot> scan;

    public UserMessageSearch(UserChatService service, UUID scope, boolean groupScope, String query, Consumer<Progress> progress) {
        if (query == null || query.isBlank() || query.strip().length() > 200) throw new IllegalArgumentException("Nhập từ khóa từ 1 đến 200 ký tự.");
        this.service = service; this.scope = scope; this.groupScope = groupScope;
        this.query = query.strip(); this.progress = progress;
        sessionMarker = service.session().sessionToken().orElse(null);
    }

    public synchronized CompletableFuture<Result> page(String cursor) {
        if (cancelled) return CompletableFuture.failedFuture(new CancellationException());
        if (scan == null) scan = CompletableFuture.supplyAsync(this::scan);
        return scan.thenApply(snapshot -> {
            checkActive();
            int offset = cursor == null ? 0 : Integer.parseInt(cursor);
            if (offset < 0 || offset > snapshot.hits().size()) throw new IllegalArgumentException("Cursor tìm kiếm không hợp lệ.");
            int end = Math.min(offset + 50, snapshot.hits().size()); boolean more = end < snapshot.hits().size();
            return new Result(new CursorPage<>(snapshot.hits().subList(offset, end), more ? Integer.toString(end) : null, more),
                    snapshot.scanned(), snapshot.unavailableGroups(), snapshot.unreadableMessages());
        });
    }

    public Optional<ConversationSummaryDto> conversation(UUID id) { return Optional.ofNullable(conversations.get(id)); }

    private Snapshot scan() {
        Map<UUID, MessageSearchHitDto> hits = new HashMap<>();
        List<UUID> groups = new ArrayList<>();
        if (scope == null) {
            String cursor = null;
            do {
                String before = cursor;
                var page = await(() -> service.conversations(before));
                for (var row : page.items()) {
                    conversations.put(row.id(), row);
                    if (row.type() == ConversationType.GROUP) groups.add(row.id());
                }
                cursor = page.hasMore() ? page.nextCursor() : null;
            } while (cursor != null);
        } else if (groupScope) groups.add(scope);
        if (scope == null || !groupScope) {
            String cursor = null;
            do {
                String before = cursor;
                var page = await(() -> service.search(scope, query, before));
                page.items().forEach(hit -> hits.put(hit.messageId(), hit));
                cursor = page.hasMore() ? page.nextCursor() : null;
            } while (cursor != null);
        }
        int scanned = 0, unavailable = 0, unreadable = 0;
        String needle = query.toLowerCase(Locale.ROOT);
        for (UUID group : groups) {
            try {
                if (!await(() -> service.prepareGroup(group))) {
                    unavailable++; progress.accept(new Progress(scanned, unavailable));
                }
                String cursor = null;
                do {
                    String before = cursor;
                    var page = await(() -> service.history(group, before));
                    for (var message : page.items()) {
                        checkActive(); scanned++;
                        if (message.recalledAt() != null) continue;
                        var text = service.searchableText(message);
                        if (text.isEmpty()) { unreadable++; continue; }
                        int match = text.get().toLowerCase(Locale.ROOT).indexOf(needle);
                        if (match >= 0) {
                            int start = Math.max(0, match - 40); int end = Math.min(text.get().length(), start + 180);
                            hits.put(message.id(), new MessageSearchHitDto(message.id(), group, message.senderUserId(), message.createdAt(), text.get().substring(start, end)));
                        }
                    }
                    progress.accept(new Progress(scanned, unavailable));
                    cursor = page.hasMoreOlder() ? page.nextCursor() : null;
                } while (cursor != null);
            } catch (CompletionException error) {
                if (!(error.getCause() instanceof ApiClientException api) || (api.httpStatus() != 403 && api.httpStatus() != 404)) throw error;
                if (api.apiError().filter(e -> e.code() == ErrorCode.E2EE_DEVICE_UNTRUSTED).isPresent()) {
                    unavailable++;
                    progress.accept(new Progress(scanned, unavailable));
                }
                // Membership can be removed while scanning. Drop every hit from that group.
                hits.values().removeIf(hit -> hit.conversationId().equals(group));
            }
        }
        checkActive();
        var sorted = hits.values().stream().sorted(Comparator.comparing(MessageSearchHitDto::createdAt)
                .thenComparing(hit -> hit.messageId().toString()).reversed()).toList();
        return new Snapshot(sorted, scanned, unavailable, unreadable);
    }

    private <T> T await(Supplier<CompletableFuture<T>> task) {
        checkActive(); var future = task.get(); request = future;
        if (cancelled) future.cancel(true);
        try { T value = future.join(); checkActive(); return value; }
        finally { if (request == future) request = null; }
    }
    private void checkActive() {
        if (cancelled || !Objects.equals(sessionMarker, service.session().sessionToken().orElse(null))) throw new CancellationException();
    }
    @Override public synchronized void close() {
        cancelled = true;
        if (request != null) request.cancel(true);
        if (scan != null) scan.cancel(true);
        conversations.clear();
    }
}
