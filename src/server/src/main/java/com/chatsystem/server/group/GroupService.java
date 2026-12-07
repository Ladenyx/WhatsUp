package com.chatsystem.server.group;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.e2ee.E2eeModels.Rotation;
import com.chatsystem.server.e2ee.E2eeService;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.dto.group.GroupRequests;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GroupService {
    private static final int MAX_MEMBERS = 100;
    private final GroupRepository repository;
    private final E2eeService encryption;
    private final TransactionTemplate transactions;
    private final SocketEventDispatcher dispatcher;

    public GroupService(GroupRepository repository, PlatformTransactionManager manager, SocketEventDispatcher dispatcher, E2eeService encryption) {
        this.encryption = encryption;
        this.repository = repository;
        this.transactions = new TransactionTemplate(manager);
        this.dispatcher = dispatcher;
    }

    public GroupDetailDto create(UUID actor, GroupRequests.Create request) {
        String name = validName(request.name());
        Set<UUID> invited = validMembers(request.memberIds());
        if (invited.contains(actor) || invited.size() >= MAX_MEMBERS) {
            throw invalid("Chọn từ 1 đến 99 người khác để tạo nhóm.");
        }
        var change = transactions.execute(status -> {
            repository.lockCreation(request.groupId());
            var existing = repository.lockConversation(request.groupId());
            if (existing != null) {
                var current = requireGroup(actor, existing, false);
                Set<UUID> ids = new HashSet<>(current.members().stream().map(GroupDetailDto.Member::userId).toList());
                ids.remove(actor);
                if (!Objects.equals(existing.creator(), actor) || !name.equals(existing.name()) || !ids.equals(invited)) {
                    throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT, "ID nhóm đã được sử dụng cho yêu cầu khác.");
                }
                return new Change(current, Set.of(), false);
            }
            requireEligible(actor, invited);
            var stored = repository.insertGroup(request.groupId(), actor, name);
            invited.forEach(user -> repository.addMember(stored.id(), user));
            var group = detail(stored);
            return new Change(group, recipients(group), true);
        });
        return publish(change, SocketEventType.GROUP_CREATED);
    }

    public GroupDetailDto detail(UUID actor, UUID group) {
        return transactions.execute(status -> requireGroup(actor, repository.lockConversation(group), false));
    }

    public List<GroupDetailDto.Candidate> candidates(UUID actor, UUID group) {
        return transactions.execute(status -> {
            if (group != null) requireGroup(actor, repository.lockConversation(group), true);
            return repository.candidates(actor, group);
        });
    }

    public GroupDetailDto rename(UUID actor, UUID group, String proposedName) {
        String name = validName(proposedName);
        var change = transactions.execute(status -> {
            var current = requireGroup(actor, repository.lockConversation(group), true);
            if (name.equals(current.name())) return new Change(current, Set.of(), false);
            repository.rename(group, name);
            return new Change(new GroupDetailDto(group,name,current.createdByUserId(),current.createdAt(),current.members()),
                    recipients(current),true);
        });
        return publish(change, SocketEventType.GROUP_RENAMED);
    }

    public GroupDetailDto addMembers(UUID actor, UUID group, List<UUID> userIds) {
        return addMembers(actor, null, group, userIds, null);
    }

    public GroupDetailDto addMembers(UUID actor, UUID device, UUID group, List<UUID> userIds, Rotation rotation) {
        Set<UUID> requested = validMembers(userIds);
        var change = transactions.execute(status -> {
            var current = requireGroup(actor, repository.lockConversation(group), true);
            Set<UUID> newIds = new HashSet<>(requested);
            current.members().forEach(member -> newIds.remove(member.userId()));
            if (current.members().size() + newIds.size() > MAX_MEMBERS) throw invalid("Nhóm tối đa 100 thành viên.");
            requireEligible(actor, newIds);
            newIds.forEach(user -> repository.addMember(group, user));
            if (!newIds.isEmpty()) encryption.rotate(actor, device, group, rotation, repository.members(group));
            var updated = new GroupDetailDto(group,current.name(),current.createdByUserId(),current.createdAt(),repository.members(group));
            return new Change(updated, recipients(updated), !newIds.isEmpty());
        });
        return publish(change, SocketEventType.GROUP_MEMBERS_CHANGED);
    }

    public GroupDetailDto grantAdmin(UUID actor, UUID group, UUID target, GroupMemberRole role) {
        if (role != GroupMemberRole.ADMIN) throw invalid("Chức năng này chỉ cấp quyền Admin nhóm.");
        var change = transactions.execute(status -> {
            var current = requireGroup(actor, repository.lockConversation(group), true);
            var member = current.members().stream().filter(row -> row.userId().equals(target)).findFirst()
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Người dùng không còn trong nhóm."));
            if (member.role() == GroupMemberRole.ADMIN) return new Change(current, Set.of(), false);
            repository.grantAdmin(group, target);
            var updated = new GroupDetailDto(group,current.name(),current.createdByUserId(),current.createdAt(),repository.members(group));
            return new Change(updated, recipients(updated), true);
        });
        return publish(change, SocketEventType.GROUP_ROLE_UPDATED);
    }

    public GroupDetailDto removeMember(UUID actor, UUID group, UUID target) {
        return removeMember(actor, null, group, target, null);
    }

    public GroupDetailDto removeMember(UUID actor, UUID device, UUID group, UUID target, Rotation rotation) {
        var change = transactions.execute(status -> {
            var current = requireGroup(actor, repository.lockConversation(group), true);
            var member = current.members().stream().filter(row -> row.userId().equals(target)).findFirst();
            if (member.isEmpty()) return new Change(current, Set.of(), false);
            long admins = current.members().stream().filter(row -> row.role() == GroupMemberRole.ADMIN).count();
            if (member.get().role() == GroupMemberRole.ADMIN && admins == 1) {
                throw new ApiException(ErrorCode.LAST_GROUP_ADMIN_REQUIRED, "Nhóm phải còn ít nhất một Admin.");
            }
            if (actor.equals(target)) throw invalid("Không tự xóa chính mình qua chức năng này.");
            repository.removeMember(group, target);
            encryption.rotate(actor, device, group, rotation, repository.members(group));
            var updated = new GroupDetailDto(group,current.name(),current.createdByUserId(),current.createdAt(),repository.members(group));
            // Include the removed account in this metadata-only invalidation notice.
            return new Change(updated, recipients(current), true);
        });
        return publish(change, SocketEventType.GROUP_MEMBERS_CHANGED);
    }

    private GroupDetailDto requireGroup(UUID actor, GroupRepository.StoredGroup stored, boolean adminRequired) {
        if (stored == null || stored.type() != ConversationType.GROUP) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm.");
        }
        if (stored.closedAt() != null) throw new ApiException(ErrorCode.GROUP_CLOSED, "Nhóm đã đóng.");
        var group = detail(stored);
        var role = group.members().stream().filter(row -> row.userId().equals(actor)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_CONVERSATION_MEMBER, "Bạn không còn là thành viên nhóm."));
        if (adminRequired && role.role() != GroupMemberRole.ADMIN) {
            throw new ApiException(ErrorCode.GROUP_ADMIN_REQUIRED, "Chỉ Admin nhóm được thực hiện thao tác này.");
        }
        return group;
    }

    private GroupDetailDto detail(GroupRepository.StoredGroup stored) {
        return new GroupDetailDto(stored.id(),stored.name(),stored.creator(),stored.createdAt(),repository.members(stored.id()));
    }

    private void requireEligible(UUID actor, Set<UUID> ids) {
        ids.stream().sorted().forEach(target -> {
            repository.requireRelationshipLock(actor, target);
            if (!repository.isEligibleFriend(actor, target)) {
                throw invalid("Thành viên mới phải là bạn đang hoạt động và không chặn người mời.");
            }
        });
    }

    private GroupDetailDto publish(Change change, SocketEventType type) {
        if (change.changed()) {
            Map<String, Object> payload = Map.of("conversationId", change.group().id());
            change.recipients().forEach(user -> dispatcher.sendToUser(user,type,null,payload,null));
        }
        return change.group();
    }

    private static Set<UUID> recipients(GroupDetailDto group) {
        return Set.copyOf(group.members().stream().map(GroupDetailDto.Member::userId).toList());
    }

    private static Set<UUID> validMembers(List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() >= MAX_MEMBERS || ids.stream().anyMatch(Objects::isNull)
                || new HashSet<>(ids).size() != ids.size()) throw invalid("Danh sách thành viên phải có 1–99 người, không trùng nhau.");
        return Set.copyOf(ids);
    }

    private static String validName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 100) throw invalid("Tên nhóm phải có 1–100 ký tự.");
        return name.strip();
    }

    private static ApiException invalid(String message) { return new ApiException(ErrorCode.VALIDATION_ERROR, message); }
    private record Change(GroupDetailDto group, Set<UUID> recipients, boolean changed) {}
}
