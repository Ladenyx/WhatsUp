package com.chatsystem.common.dto.group;

import com.chatsystem.common.domain.GroupMemberRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Group metadata only; contains no messages, ciphertext, or encryption keys. */
public record GroupDetailDto(UUID id, String name, UUID createdByUserId, Instant createdAt, List<Member> members) {
    public GroupDetailDto {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(createdAt, "createdAt");
        members = List.copyOf(Objects.requireNonNull(members, "members"));
    }

    public record Summary(UUID id, String name, Instant createdAt, int memberCount) {}

    public record Member(UUID userId, String username, String fullName, GroupMemberRole role) {}
    public record Candidate(UUID userId, String username, String fullName) {}
}
