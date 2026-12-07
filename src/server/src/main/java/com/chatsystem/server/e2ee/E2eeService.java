package com.chatsystem.server.e2ee;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.crypto.GroupCrypto;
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
        if (deviceId == null || !deviceId.equals(proposed.id()) || !user.equals(proposed.userId())) throw invalid();
        try {
            GroupCrypto.publicKey("X25519", proposed.encryptionPublicKey());
            GroupCrypto.publicKey("Ed25519", proposed.signingPublicKey());
        } catch (RuntimeException e) { throw invalid(); }
        boolean created = Boolean.TRUE.equals(transactions.execute(status -> {
            repository.lockDevice(deviceId);
            var existing = repository.device(deviceId);
            if (existing != null && existing.equals(proposed)) return false;
            if (repository.deviceExists(deviceId)) throw new ApiException(ErrorCode.FORBIDDEN, "Không được thay chủ sở hữu hoặc public key của thiết bị.");
            repository.insertDevice(proposed); return true;
        }));
        if (created) {
            for (UUID group : repository.groups(user)) {
                notifyMembers(group, SocketEventType.E2EE_KEYS_REQUESTED);
            }
        }
        return proposed;
    }

    public Context context(UUID user, UUID device, UUID group, List<UUID> additionalUsers) {
        return transactions.execute(status -> {
            var members = requireGroup(user, group, false);
            boolean admin = members.stream().anyMatch(m -> m.userId().equals(user) && m.role() == GroupMemberRole.ADMIN);
            requireDevice(user, device);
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
            var members = requireGroup(user, group, false);
            Device issuer = requireDevice(user, device);
            Set<UUID> allowed = new HashSet<>(repository.devices(members.stream().map(GroupDetailDto.Member::userId).toList())
                    .stream().map(Device::id).toList());
            Set<UUID> epochs = new HashSet<>(repository.epochs(group).stream().map(Epoch::id).toList());
            int inserted = 0;
            for (var envelope : request.envelopes()) {
                validateEnvelope(group, envelope, issuer, allowed);
                if (!epochs.contains(envelope.epochId()) || !repository.hasEnvelope(envelope.epochId(), device)) throw invalid();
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
    private static ApiException pending() { return new ApiException(ErrorCode.E2EE_DEVICE_UNTRUSTED, "Thiết bị đang chờ cấp khóa nhóm."); }
    private static ApiException stale() { return new ApiException(ErrorCode.E2EE_EPOCH_STALE, "Khóa nhóm đã thay đổi. Tải lại nhóm rồi thử lại."); }
}
