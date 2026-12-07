package com.chatsystem.common.dto.group;

import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.dto.e2ee.E2eeModels.Rotation;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Small request records for the group-management endpoints (U-19–U-23). */
public final class GroupRequests {
    private GroupRequests() {}

    public record Create(UUID groupId, String name, List<UUID> memberIds) {
        public Create {
            Objects.requireNonNull(groupId, "groupId");
            memberIds = List.copyOf(Objects.requireNonNull(memberIds, "memberIds"));
        }
    }

    public record Rename(String name) {}

    public record Members(List<UUID> userIds, Rotation rotation) {
        public Members(List<UUID> userIds) { this(userIds, null); }
        public Members { userIds = List.copyOf(Objects.requireNonNull(userIds, "userIds")); }
    }

    public record Role(GroupMemberRole role) {}
}
