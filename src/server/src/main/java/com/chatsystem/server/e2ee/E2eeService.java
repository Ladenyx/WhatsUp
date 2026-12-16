package com.chatsystem.server.e2ee;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.crypto.E2eeBackupCrypto;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.group.GroupRepository;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class E2eeService {
    private final E2eeRepository repository;
    private final GroupRepository groups;
    private final TransactionTemplate transactions;
    private final SocketEventDispatcher dispatcher;

    public E2eeService(E2eeRepository repository, GroupRepository groups,
            PlatformTransactionManager manager, SocketEventDispatcher dispatcher) {
        this.repository = repository; this.groups = groups;
        transactions = new TransactionTemplate(manager); this.dispatcher = dispatcher;
    }

    public Device register(UUID user, UUID deviceId, Device proposed) {
        if (proposed == null || deviceId == null || !deviceId.equals(proposed.id()) || !user.equals(proposed.userId())) throw invalid();
        try {
            GroupCrypto.publicKey("X25519", proposed.encryptionPublicKey());
            GroupCrypto.publicKey("Ed25519", proposed.signingPublicKey());
        } catch (RuntimeException e) { throw invalid(); }
        Boolean initial = transactions.execute(status -> {
            repository.lockUser(user);
            repository.lockDevice(deviceId);
            var existing = repository.device(deviceId);
            if (proposed.equals(existing)) return null;
            if (repository.deviceExists(deviceId)) throw new ApiException(ErrorCode.FORBIDDEN,
                    "Không được thay chủ sở hữu hoặc public key của thiết bị.");
            boolean first = !repository.hasHistory(user);
            repository.insertDevice(proposed, first);
            return first;
        });
        if (Boolean.TRUE.equals(initial)) requestKeys(user);
        if (Boolean.FALSE.equals(initial)) {
            var trusted = repository.devices(List.of(user)).stream().map(Device::id).toList();
            dispatcher.sendToDevices(user, SocketEventType.E2EE_DEVICE_TRUST_REQUESTED, null,
                    Map.of("deviceId", deviceId), null, trusted::contains);
        }
        return proposed;
    }

    public List<DeviceState> devices(UUID user) {
        return repository.list(user);
    }

    public BackupStatus current(UUID user, UUID actor) {
        return transactions.execute(status -> {
            repository.lockUser(user);
            owned(user, actor);
            return new BackupStatus(repository.current(user), repository.replaced(user),
                    repository.trusted(actor), repository.groups(user));
        });
    }

    public Backup replace(UUID user, UUID actor, BackupWrite request) {
        return transactions.execute(status -> {
            repository.lockUser(user);
            Device device = requireDevice(user, actor);
            if (!E2eeBackupCrypto.validWrite(device, request)) throw invalid();
            Backup backup = repository.current(user);
            if (request.expectedRevision() != (backup == null ? 0 : backup.revision())) {
                throw new ApiException(ErrorCode.E2EE_BACKUP_REVISION_CONFLICT,
                        "Bản sao lưu đã thay đổi. Mở lại màn hình để tải bản mới.");
            }
            repository.replace(user, request.backup());
            return request.backup();
        });
    }

    public void approve(UUID user, UUID actor, UUID target, Approval proof) {
        transactions.executeWithoutResult(status -> {
            repository.lockUser(user);
            Device source = requireDevice(user, actor);
            Device proposed = owned(user, target);
            if (repository.trusted(target) || !E2eeBackupCrypto.validApproval(source, proposed, proof)) throw pending();
            repository.trust(target, actor, proof);
        });
        trusted(user, target);
    }

    public void recover(UUID user, UUID actor, UUID target, Recovery proof) {
        transactions.executeWithoutResult(status -> {
            repository.lockUser(user);
            Device proposed = owned(user, target);
            if (!target.equals(actor) || repository.trusted(target)
                    || !E2eeBackupCrypto.validRecovery(proposed, repository.current(user), proof)) throw pending();
            repository.trust(target, null, proof);
        });
        trusted(user, target);
    }

    public void revoke(UUID user, UUID actor, UUID target, Revocation proof) {
        transactions.executeWithoutResult(status -> {
            repository.lockUser(user);
            if (!E2eeBackupCrypto.validRevocation(requireDevice(user, actor), owned(user, target), proof)) throw pending();
            repository.revoke(target);
        });
        dispatcher.sendToUser(user, SocketEventType.E2EE_DEVICE_REVOKED, null, Map.of("deviceId", target), null);
    }

    private void trusted(UUID user, UUID target) {
        dispatcher.sendToUser(user, SocketEventType.E2EE_DEVICE_TRUSTED, null, Map.of("deviceId", target), null);
        requestKeys(user);
    }

    private void requestKeys(UUID user) {
        for (UUID group : repository.groups(user)) notifyMembers(group, SocketEventType.E2EE_KEYS_REQUESTED);
    }

    public Context context(UUID user, UUID device, UUID group, List<UUID> additionalUsers) {
        return transactions.execute(status -> {
            requireDevice(user, device);
            var members = requireGroup(user, group, false);
            boolean admin = members.stream().anyMatch(m -> m.userId().equals(user) && m.role() == GroupMemberRole.ADMIN);
            Set<UUID> users = new HashSet<>(members.stream().map(GroupDetailDto.Member::userId).toList());
            if (!additionalUsers.isEmpty() && !admin) throw new ApiException(ErrorCode.GROUP_ADMIN_REQUIRED, "Chỉ Admin nhóm được thêm người.");
            if (additionalUsers.size() > 99) throw invalid();
            for (UUID target : additionalUsers) {
                if (!users.contains(target) && !groups.isEligibleFriend(user, target)) throw invalid();
                users.add(target);
            }
            var devices = repository.devices(users);
            var epochs = repository.epochs(group);
            List<Target> missing = new ArrayList<>();
            for (var epoch : epochs) for (var target : devices) {
                if (!repository.hasEnvelope(epoch.id(), target.id())) missing.add(new Target(epoch.id(), target));
            }
            return new Context(group, admin, repository.activeEpoch(group), epochs, devices,
                    repository.envelopes(group, device), missing);
        });
    }

    public void initialize(UUID user, UUID device, UUID group, Rotation rotation) {
        transactions.executeWithoutResult(status -> {
            requireDevice(user, device);
            var members = requireGroup(user, group, true);
            UUID current = repository.activeEpoch(group);
            if (current != null) {
                if (current.equals(rotation.newEpochId())) return; // same initialization retried
                throw stale();
            }
            rotate(user, device, group, rotation, members);
        });
        notifyMembers(group, SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE);
    }

    /** Called within the SAME transaction and group-row lock as membership updates. */
    public void rotate(UUID user, UUID device, UUID group, Rotation rotation, List<GroupDetailDto.Member> members) {
        UUID current = repository.activeEpoch(group);
        if (current == null && rotation == null) return; // metadata-only group, not initialized yet
        if (rotation == null || !Objects.equals(current, rotation.expectedEpochId())) throw stale();
        Device issuer = requireDevice(user, device);
        if (current != null && !repository.hasEnvelope(current, device)) throw pending();
        if (rotation.newEpochId() == null || repository.epochs(group).stream().anyMatch(e -> e.id().equals(rotation.newEpochId()))) throw invalid();
        var devices = repository.devices(members.stream().map(GroupDetailDto.Member::userId).toList());
        Set<UUID> targetIds = new HashSet<>(devices.stream().map(Device::id).toList());
        Set<UUID> required = new HashSet<>(targetIds);
        var historical = new HashSet<>(repository.epochs(group).stream().map(Epoch::id).toList());
        Set<String> unique = new HashSet<>();
        for (var envelope : rotation.envelopes()) {
            validateEnvelope(group, envelope, issuer, targetIds);
            if (!unique.add(envelope.epochId() + ":" + envelope.recipientDeviceId())) throw invalid();
            if (rotation.newEpochId().equals(envelope.epochId())) required.remove(envelope.recipientDeviceId());
            else if (!historical.contains(envelope.epochId()) || !repository.hasEnvelope(envelope.epochId(), device)) throw invalid();
        }
        if (!required.isEmpty()) throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu khóa cho thiết bị thành viên; tải lại nhóm rồi thử lại.");
        repository.rotate(group, rotation.newEpochId());
        rotation.envelopes().forEach(repository::insertEnvelope);
    }

    public void share(UUID user, UUID device, UUID group, Share request) {
        boolean changed = Boolean.TRUE.equals(transactions.execute(status -> {
            Device issuer = requireDevice(user, device);
            var members = requireGroup(user, group, false);
            Set<UUID> allowed = new HashSet<>(repository.devices(members.stream().map(GroupDetailDto.Member::userId).toList())
                    .stream().map(Device::id).toList());
            Set<UUID> epochs = new HashSet<>(repository.epochs(group).stream().map(Epoch::id).toList());
            int inserted = 0;
            for (var envelope : request.envelopes()) {
                validateEnvelope(group, envelope, issuer, allowed);
                if (!epochs.contains(envelope.epochId())) throw invalid();
                // A restored device can bootstrap only its own envelope for an epoch already issued to its account.
                if (!repository.hasEnvelope(envelope.epochId(), device)
                        && !(device.equals(envelope.recipientDeviceId()) && repository.accountHasEnvelope(user, envelope.epochId()))) {
                    throw invalid();
                }
                inserted += repository.insertEnvelope(envelope);
            }
            return inserted > 0;
        }));
        if (changed) notifyMembers(group, SocketEventType.E2EE_KEY_ENVELOPE_AVAILABLE);
    }

    private void validateEnvelope(UUID group, Envelope envelope, Device issuer, Set<UUID> recipients) {
        if (!issuer.id().equals(envelope.issuerDeviceId()) || !recipients.contains(envelope.recipientDeviceId())) throw invalid();
        try {
            if (GroupCrypto.decode(envelope.nonce()).length != 12 || GroupCrypto.decode(envelope.wrappedKey()).length != 48
                    || !GroupCrypto.verify(group, envelope, issuer.signingPublicKey())) throw invalid();
        } catch (IllegalArgumentException e) { throw invalid(); }
    }

    public Device requireDevice(UUID user, UUID id) {
        Device device = owned(user, id);
        if (!repository.trusted(id)) throw pending();
        return device;
    }

    private Device owned(UUID user, UUID id) {
        var device = id == null ? null : repository.device(id);
        if (device == null || !device.userId().equals(user)) throw pending();
        return device;
    }
    private List<GroupDetailDto.Member> requireGroup(UUID user, UUID group, boolean admin) {
        var stored = groups.lockConversation(group);
        if (stored == null || stored.type() != ConversationType.GROUP || stored.closedAt() != null) throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm.");
        var members = groups.members(group);
        var member = members.stream().filter(m -> m.userId().equals(user)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_CONVERSATION_MEMBER, "Bạn không còn trong nhóm."));
        if (admin && member.role() != GroupMemberRole.ADMIN) throw new ApiException(ErrorCode.GROUP_ADMIN_REQUIRED, "Chỉ Admin nhóm được khởi tạo khóa.");
        return members;
    }
    private void notifyMembers(UUID group, SocketEventType type) {
        for (var member : groups.members(group)) dispatcher.sendToUser(member.userId(), type, null,
                Map.of("conversationId", group), null);
    }
    private static ApiException invalid() { return new ApiException(ErrorCode.VALIDATION_ERROR, "Dữ liệu cấp khóa không hợp lệ."); }
    private static ApiException pending() { return new ApiException(ErrorCode.E2EE_DEVICE_UNTRUSTED, "Thiết bị chưa được tin cậy. Mở Hồ sơ → Khóa E2EE để khôi phục hoặc chờ xác nhận."); }
    private static ApiException stale() { return new ApiException(ErrorCode.E2EE_EPOCH_STALE, "Khóa nhóm đã thay đổi. Tải lại nhóm rồi thử lại."); }
}
