package com.chatsystem.server.group;

import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.dto.group.GroupDetailDto;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class GroupRepository {
    private final JdbcTemplate jdbc;

    public GroupRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lockCreation(UUID id) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('group:' || ?::text,0))", id);
    }

    public StoredGroup lockConversation(UUID id) {
        var rows = jdbc.query("SELECT id,type,group_name,created_by_user_id,created_at,closed_at FROM conversations WHERE id=? FOR UPDATE",
                (rs, n) -> new StoredGroup(rs.getObject("id", UUID.class), rs.getString("group_name"),
                        rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("closed_at") == null ? null : rs.getTimestamp("closed_at").toInstant(),
                        ConversationType.valueOf(rs.getString("type"))), id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public StoredGroup insertGroup(UUID id, UUID creator, String name) {
        jdbc.update("INSERT INTO conversations(id,type,group_name,created_by_user_id) VALUES (?,'GROUP',?,?)", id,name,creator);
        jdbc.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES (?,?,'ADMIN')", id,creator);
        return lockConversation(id);
    }

    public List<GroupDetailDto.Member> members(UUID group) {
        return jdbc.query("""
                SELECT u.id,u.username,u.full_name,m.role FROM conversation_members m
                JOIN users u ON u.id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL
                ORDER BY m.role,u.full_name,u.id
                """, (rs, n) -> new GroupDetailDto.Member(rs.getObject("id", UUID.class), rs.getString("username"),
                        rs.getString("full_name"), GroupMemberRole.valueOf(rs.getString("role"))), group);
    }

    public void requireRelationshipLock(UUID actor, UUID target) {
        jdbc.queryForList("""
                SELECT pg_advisory_xact_lock(hashtextextended(
                    'rel:' || LEAST(?::uuid,?::uuid)::text || ':' || GREATEST(?::uuid,?::uuid)::text,0))
                """, actor,target,actor,target);
    }

    public boolean isEligibleFriend(UUID actor, UUID target) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM friendships f JOIN users u ON u.id=? AND u.status='ACTIVE'
                    WHERE f.user_low_id=LEAST(?::uuid,?::uuid) AND f.user_high_id=GREATEST(?::uuid,?::uuid)
                    AND NOT EXISTS (SELECT 1 FROM blocks b WHERE
                        (b.blocker_id=? AND b.blocked_id=?) OR (b.blocker_id=? AND b.blocked_id=?)))
                """, Boolean.class,target,actor,target,actor,target,actor,target,target,actor));
    }

    public List<GroupDetailDto.Candidate> candidates(UUID actor, UUID group) {
        List<Object> args = new ArrayList<>(List.of(actor,actor,actor,actor,actor));
        String excludeMembers = "";
        if (group != null) {
            excludeMembers = " AND NOT EXISTS (SELECT 1 FROM conversation_members m WHERE m.conversation_id=? AND m.user_id=u.id AND m.left_at IS NULL)";
            args.add(group);
        }
        return jdbc.query("""
                SELECT u.id,u.username,u.full_name FROM friendships f
                JOIN users u ON u.id=CASE WHEN f.user_low_id=? THEN f.user_high_id ELSE f.user_low_id END
                WHERE (f.user_low_id=? OR f.user_high_id=?) AND u.status='ACTIVE'
                AND NOT EXISTS (SELECT 1 FROM blocks b WHERE
                    (b.blocker_id=? AND b.blocked_id=u.id) OR (b.blocker_id=u.id AND b.blocked_id=?))
                """ + excludeMembers + " ORDER BY u.full_name,u.username,u.id",
                (rs, n) -> new GroupDetailDto.Candidate(rs.getObject("id", UUID.class),
                        rs.getString("username"), rs.getString("full_name")), args.toArray());
    }

    public void addMember(UUID group, UUID user) {
        jdbc.update("""
                INSERT INTO conversation_members(conversation_id,user_id,role) VALUES (?,?,'MEMBER')
                ON CONFLICT (conversation_id,user_id) DO UPDATE SET role='MEMBER',joined_at=CURRENT_TIMESTAMP,left_at=NULL
                WHERE conversation_members.left_at IS NOT NULL
                """, group,user);
    }

    public void rename(UUID group, String name) {
        jdbc.update("UPDATE conversations SET group_name=? WHERE id=?", name,group);
    }

    public void grantAdmin(UUID group, UUID user) {
        jdbc.update("UPDATE conversation_members SET role='ADMIN' WHERE conversation_id=? AND user_id=? AND left_at IS NULL", group,user);
    }

    public void removeMember(UUID group, UUID user) {
        jdbc.update("UPDATE conversation_members SET left_at=CURRENT_TIMESTAMP WHERE conversation_id=? AND user_id=? AND left_at IS NULL", group,user);
    }

    public OffsetPage<GroupDetailDto.Summary> adminGroups(String name, String sortBy, SortDirection direction, int page, int size) {
        String query = name == null ? "" : name.strip();
        if (query.length() > 100 || page < 0 || size < 1 || size > ApiHeaders.MAX_PAGE_SIZE) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Bộ lọc hoặc phân trang nhóm không hợp lệ.");
        }
        String column = switch (sortBy) {
            case "name" -> "lower(c.group_name)";
            case "createdAt" -> "c.created_at";
            default -> throw new ApiException(ErrorCode.VALIDATION_ERROR, "Chỉ sắp xếp theo name hoặc createdAt.");
        };
        Long total = jdbc.queryForObject("SELECT count(*) FROM conversations c WHERE c.type='GROUP' AND strpos(lower(c.group_name),lower(?))>0", Long.class, query);
        String order = direction == SortDirection.ASC ? " ASC" : " DESC";
        var rows = jdbc.query("""
                SELECT c.id,c.group_name,c.created_at,
                       (SELECT count(*) FROM conversation_members m WHERE m.conversation_id=c.id AND m.left_at IS NULL) member_count
                FROM conversations c WHERE c.type='GROUP' AND strpos(lower(c.group_name),lower(?))>0
                """ + " ORDER BY " + column + order + ",c.id" + order + " LIMIT ? OFFSET ?", (rs, n) ->
                new GroupDetailDto.Summary(rs.getObject("id", UUID.class), rs.getString("group_name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getInt("member_count")), query, size, (long) page * size);
        return OffsetPage.of(rows, page, size, total == null ? 0 : total);
    }

    public GroupDetailDto adminDetail(UUID id) {
        var rows = jdbc.query("SELECT id,group_name,created_by_user_id,created_at FROM conversations WHERE id=? AND type='GROUP'",
                (rs, n) -> new GroupDetailDto(rs.getObject("id", UUID.class), rs.getString("group_name"),
                        rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(), members(id)), id);
        if (rows.isEmpty()) throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm.");
        return rows.getFirst();
    }

    public record StoredGroup(UUID id, String name, UUID creator, Instant createdAt, Instant closedAt, ConversationType type) {}
}
