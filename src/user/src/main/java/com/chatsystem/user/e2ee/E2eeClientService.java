package com.chatsystem.user.e2ee;

import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.crypto.E2eeBackupCrypto;
import com.chatsystem.common.crypto.GroupCrypto.Identity;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.desktop.client.RestApiClient;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Session-owned keys and plaintext. REST transfers only public material or authenticated envelopes. */
public final class E2eeClientService implements AutoCloseable {
    private final RestApiClient rest;
    private final Identity identity;
    private final Map<UUID, byte[]> keys = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> active = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, Decoded>> plaintext = new ConcurrentHashMap<>();
    private final Map<UUID, SendMessageRequest> outgoing = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<?>> work = new HashMap<>();
    private record Decoded(String text, boolean readable) {}
    private volatile boolean closed;
    private final LocalKeyStore store;
    private static final String BACKUPS = "/api/v1/e2ee/backups";

    public E2eeClientService(RestApiClient rest, Identity identity, LocalKeyStore store) {
        this.rest = rest;
        this.identity = identity;
        this.store = store;
    }

    public CompletableFuture<BackupStatus> status() {
        return rest.getAsync(BACKUPS + "/current", BackupStatus.class);
    }

    public boolean synced(BackupStatus status) {
        return status.trusted() && status.current() != null && store.synced(identity.device(), status.current().revision());
    }

    public CompletableFuture<Void> saveBackup(BackupStatus shown, String oldCode, String newCode) {
        return status().thenAcceptAsync(latest -> {
            if (!latest.trusted()) throw new IllegalStateException("Thiết bị cần được xác nhận trước khi sao lưu.");
            if (!Objects.equals(shown.current(), latest.current())) {
                throw new IllegalStateException("Bản sao lưu đã thay đổi. Hãy mở lại màn hình.");
            }
            var device = identity.device();
            var snapshot = new HashMap<UUID, String>();
            Backup previous = latest.current();
            if (previous != null) {
                snapshot.putAll(E2eeBackupCrypto.open(device.userId(), previous, oldCode).keys());
            }
            for (UUID group : latest.groups()) {
                queued(group, () -> {
                    var context = fetch(group, List.of());
                    for (var epoch : context.epochs()) {
                        byte[] key = keys.get(epoch.id());
                        if (key == null) throw new IllegalStateException("Đang chờ khóa lịch sử. Khôi phục hoặc đồng bộ trước khi đổi mã.");
                        snapshot.put(epoch.id(), GroupCrypto.encode(key));
                    }
                    return null;
                }).join();
            }
            var write = E2eeBackupCrypto.seal(identity, previous == null ? 0 : previous.revision(), newCode, snapshot);
            if (closed) throw new CancellationException();
            var saved = rest.putAsync(BACKUPS, write, Backup.class).join();
            if (!write.backup().equals(saved)) throw new IllegalStateException("Không xác minh được bản sao lưu đã ghi.");
            store.markSynced(device, saved.revision());
        });
    }

    public CompletableFuture<Boolean> restoreBackup(String code) {
        return status().thenApplyAsync(status -> {
            Backup backup = status.current();
            if (backup == null) throw new IllegalStateException("Chưa có bản sao lưu để khôi phục.");
            var device = identity.device();
            var contents = E2eeBackupCrypto.open(device.userId(), backup, code);
            if (closed) throw new CancellationException();
            if (!status.trusted()) {
                var proof = E2eeBackupCrypto.recover(identity, backup.revision(), contents);
                rest.postEmptyAsync("/api/v1/e2ee/devices/" + device.id() + "/trust/recovery", proof).join();
            }
            boolean complete = true;
            for (UUID group : status.groups()) {
                complete &= queued(group, () -> restoreGroup(group, contents.keys())).join();
            }
            if (complete) store.markSynced(device, backup.revision());
            return complete;
        });
    }

    private boolean restoreGroup(UUID group, Map<UUID, String> recovered) {
        var context = fetch(group, List.of());
        List<Envelope> own = new ArrayList<>();
        for (var epoch : context.epochs()) {
            String encoded = recovered.get(epoch.id());
            if (!keys.containsKey(epoch.id()) && encoded != null) {
                own.add(GroupCrypto.wrap(group, epoch.id(), identity, identity.device(), GroupCrypto.decode(encoded)));
            }
        }
        // Import only committed self-envelopes, so a restart uses the same identity and permission checks.
        if (!own.isEmpty()) {
            rest.postEmptyAsync("/api/v1/groups/" + group + "/envelopes", new Share(own)).join();
            context = fetch(group, List.of());
        }
        return context.epochs().stream().allMatch(epoch -> keys.containsKey(epoch.id()));
    }

    private synchronized <T> CompletableFuture<T> queued(UUID group, Supplier<T> task) {
        var previous = work.getOrDefault(group, CompletableFuture.completedFuture(null));
        var next = previous.handle((value, error) -> null).thenApplyAsync(ignored -> {
            if (closed) throw new CancellationException();
            return task.get();
        });
        work.put(group, next);
        return next;
    }
    public CompletableFuture<Boolean> prepare(UUID group) { return queued(group, () -> ready(prepareNow(group))); }
    public boolean ready(UUID group) { return active.containsKey(group) && keys.containsKey(active.get(group)); }
    private boolean ready(Context context) { return context.activeEpochId() != null && keys.containsKey(context.activeEpochId()); }

    private Context fetch(UUID group, List<UUID> additional) {
        String query = additional.isEmpty() ? "" : "?additionalUserIds=" + String.join(",", additional.stream().map(UUID::toString).toList());
        Context context;
        try { context = rest.getAsync("/api/v1/groups/" + group + "/e2ee" + query, Context.class).join(); }
        catch (CompletionException error) {
            if (error.getCause() instanceof com.chatsystem.desktop.client.ApiClientException api
                    && (api.httpStatus() == 403 || api.httpStatus() == 404)) forget(group);
            throw error;
        }
        synchronized (this) {
            if (closed) throw new CancellationException();
            if (context.activeEpochId() == null) active.remove(group); else active.put(group, context.activeEpochId());
            for (var envelope : context.envelopes()) keys.computeIfAbsent(envelope.epochId(), ignored -> GroupCrypto.unwrap(group, identity, envelope));
        }
        return context;
    }
    private Context prepareNow(UUID group) {
        var context = fetch(group, List.of());
        if (context.activeEpochId() == null && context.admin()) {
            var rotation = rotation(group, context, null);
            try { rest.postEmptyAsync("/api/v1/groups/" + group + "/epochs", rotation).join(); }
            catch (CompletionException e) {
                // Another admin may have initialized the same group; fetch the committed winner.
                var actual = fetch(group, List.of());
                if (actual.activeEpochId() == null) throw e;
            }
            context = fetch(group, List.of());
        }
        List<Envelope> shared = new ArrayList<>();
        for (var target : context.missing()) {
            byte[] key = keys.get(target.epochId());
            if (key != null) shared.add(GroupCrypto.wrap(group, target.epochId(), identity, target.device(), key));
        }
        if (!shared.isEmpty()) rest.postEmptyAsync("/api/v1/groups/" + group + "/envelopes", new Share(shared)).join();
        return context;
    }
    public CompletableFuture<Rotation> rotation(UUID group, List<UUID> additions, UUID removedUser) {
        return queued(group, () -> {
            var context = fetch(group, additions);
            if (context.activeEpochId() != null && !ready(context)) throw new IllegalStateException("Đang chờ khóa nhóm; chưa thể thay đổi thành viên.");
            return rotation(group, context, removedUser);
        });
    }
    private Rotation rotation(UUID group, Context context, UUID removedUser) {
        UUID epoch = UUID.randomUUID();
        byte[] key = GroupCrypto.groupKey();
        List<Envelope> envelopes = new ArrayList<>();
        for (var device : context.devices()) {
            if (device.userId().equals(removedUser)) continue;
            envelopes.add(GroupCrypto.wrap(group, epoch, identity, device, key));
        }
        for (var target : context.missing()) {
            if (target.device().userId().equals(removedUser)) continue;
            byte[] historical = keys.get(target.epochId());
            if (historical != null) envelopes.add(GroupCrypto.wrap(group, target.epochId(), identity, target.device(), historical));
        }
        // Import the new key only from the server-committed envelope, never optimistically activate it.
        Arrays.fill(key, (byte) 0);
        return new Rotation(context.activeEpochId(), epoch, envelopes);
    }
    public CompletableFuture<SendMessageRequest> encrypt(SendMessageRequest draft) {
        return queued(draft.conversationId(), () -> {
            var previous = outgoing.get(draft.messageId());
            if (previous != null) return previous;
            if (draft.contentPlain() == null || draft.contentPlain().isBlank() || draft.contentPlain().length() > 8000)
                throw new IllegalArgumentException("Tin nhắn phải có từ 1 đến 8000 ký tự.");
            var context = prepareNow(draft.conversationId());
            if (!ready(context)) throw new IllegalStateException("Đang chờ thành viên có khóa online để cấp khóa nhóm.");
            var content = GroupCrypto.encrypt(draft.conversationId(), draft.messageId(), identity.device().userId(),
                    context.activeEpochId(), keys.get(context.activeEpochId()), draft.contentPlain());
            var encrypted = new SendMessageRequest(draft.messageId(), draft.conversationId(), null, content.cipher(), content.metadata());
            outgoing.put(draft.messageId(), encrypted);
            return encrypted;
        });
    }
    public void forgetOutgoing(UUID message) { outgoing.remove(message); }
    public CompletableFuture<MessageWindowResponse> decode(MessageWindowResponse window) {
        if (window.items().stream().noneMatch(m -> m.contentCipher() != null)) return CompletableFuture.completedFuture(window);
        UUID group = window.items().getFirst().conversationId();
        return queued(group, () -> {
            prepareNow(group);
            Map<UUID, Decoded> texts;
            synchronized (this) {
                if (closed) throw new CancellationException();
                texts = plaintext.computeIfAbsent(group, ignored -> new ConcurrentHashMap<>());
            }
            for (var message : window.items()) {
                if (message.contentCipher() == null) continue;
                try {
                    UUID epoch = GroupCrypto.epoch(message.cryptoMetadata());
                    byte[] key = keys.get(epoch);
                    if (key != null) texts.put(message.id(), new Decoded(GroupCrypto.decrypt(group, message.id(), message.senderUserId(), key,
                            new Content(message.contentCipher(), message.cryptoMetadata())), true));
                } catch (IllegalArgumentException e) { texts.put(message.id(), new Decoded("Không thể xác thực nội dung tin nhắn.", false)); }
            }
            return window;
        });
    }
    public String text(MessageDto message) {
        if (message.recalledAt() != null) return "Tin đã thu hồi";
        if (message.contentPlain() != null) return message.contentPlain();
        var decoded = plaintext.getOrDefault(message.conversationId(), Map.of()).get(message.id());
        return decoded == null ? "Đang chờ khóa để đọc tin nhắn." : decoded.text();
    }
    public Optional<String> searchableText(MessageDto message) {
        if (message.recalledAt() != null) return Optional.empty();
        if (message.contentPlain() != null) return Optional.of(message.contentPlain());
        var decoded = plaintext.getOrDefault(message.conversationId(), Map.of()).get(message.id());
        return decoded == null || !decoded.readable() ? Optional.empty() : Optional.of(decoded.text());
    }
    public void clearPlaintext(UUID group) { plaintext.remove(group); }
    public void forget(UUID group) {
        active.remove(group); plaintext.remove(group);
        outgoing.entrySet().removeIf(entry -> entry.getValue().conversationId().equals(group));
    }
    public void forgetMessages(UUID group, Collection<UUID> ids) {
        var texts = plaintext.get(group); if (texts != null) ids.forEach(texts::remove);
    }
    @Override public synchronized void close() {
        closed = true; keys.values().forEach(key -> Arrays.fill(key, (byte) 0));
        keys.clear(); active.clear(); plaintext.clear(); outgoing.clear();
    }
}
