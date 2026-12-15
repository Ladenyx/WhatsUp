package com.chatsystem.server.relationship;

import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.BlockedUserDto;
import com.chatsystem.common.dto.relationship.FriendRequestDto;
import com.chatsystem.common.dto.relationship.UserSearchResultDto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Persistence for the existing Auth/Friends schema; contains no HTTP or presence logic.
 * Services must begin one writable transaction and call lockPair BEFORE eligibility reads.
 * Each write reacquires that same transaction lock to reject accidental autocommit use.
 * Accept+friendship and block+unfriend+cancel must be composed in that service transaction.
 */
@Repository
public class RelationshipRepository {
    /** Identity only; live presence is supplied by PresenceService, never inferred from sessions in SQL. */
    public record Contact(UUID userId, String username, String fullName) {
    }

    private static final String ACTIVE_UNBLOCKED_USER = """
            u.status = 'ACTIVE'
            AND NOT EXISTS (
                SELECT 1 FROM blocks b
                WHERE (b.blocker_id = v.id AND b.blocked_id = u.id)
                   OR (b.blocker_id = u.id AND b.blocked_id = v.id)
            )
            """;
    private static final String REQUEST_COLUMNS = """
            r.id, r.sender_id, r.recipient_id, u.username, u.full_name,
            r.status, r.cancel_reason, r.created_at, r.resolved_at
            """;
    private final JdbcTemplate jdbc;
    private final RelationshipPairLock pairLock;

    public RelationshipRepository(JdbcTemplate jdbc, RelationshipPairLock pairLock) {
        this.jdbc = jdbc;
        this.pairLock = pairLock;
    }

    public void lockPair(UUID first, UUID second) {
        pairLock.lock(first, second);
    }

    public Optional<Contact> findActiveUser(UUID userId) {
        return jdbc.query("SELECT id, username, full_name FROM users WHERE id = ? AND status = 'ACTIVE'",
                RelationshipRepository::contact, userId).stream().findFirst();
    }

    public List<Contact> findFriends(UUID userId, String name) {
        return jdbc.query("""
                WITH viewer AS (SELECT ?::uuid AS id)
                SELECT u.id, u.username, u.full_name
                FROM friendships f CROSS JOIN viewer v
                JOIN users u ON u.id = CASE WHEN f.user_low_id = v.id THEN f.user_high_id ELSE f.user_low_id END
                WHERE v.id IN (f.user_low_id, f.user_high_id)
                AND
                """ + ACTIVE_UNBLOCKED_USER + """
                AND strpos(lower(u.full_name), lower(?)) > 0
                ORDER BY lower(u.full_name), lower(u.username), u.id
                """, RelationshipRepository::contact, userId, filter(name));
    }

    public List<UserSearchResultDto> searchUsers(UUID userId, String query) {
        String name = filter(query);
        String username = name.startsWith("@") ? name.substring(1) : name;
        if (username.isBlank()) {
            throw new IllegalArgumentException("A non-empty search query is required");
        }
        return jdbc.query("""
                WITH viewer AS (SELECT ?::uuid AS id)
                SELECT u.id, u.username, u.full_name, r.id AS request_id,
                    CASE WHEN f.user_low_id IS NOT NULL THEN 'FRIEND'
                         WHEN r.sender_id = v.id THEN 'OUTGOING'
                         WHEN r.recipient_id = v.id THEN 'INCOMING'
                         ELSE 'NONE' END AS relationship
                FROM users u CROSS JOIN viewer v
                LEFT JOIN friendships f ON f.user_low_id = LEAST(v.id, u.id) AND f.user_high_id = GREATEST(v.id, u.id)
                LEFT JOIN friend_requests r ON r.status = 'PENDING'
                    AND ((r.sender_id = v.id AND r.recipient_id = u.id) OR (r.sender_id = u.id AND r.recipient_id = v.id))
                WHERE u.id <> v.id AND
                """ + ACTIVE_UNBLOCKED_USER + """
                AND (strpos(lower(u.full_name), lower(?)) > 0 OR strpos(lower(u.username), lower(?)) > 0)
                ORDER BY lower(u.full_name), lower(u.username), u.id
                """, (rs, n) -> new UserSearchResultDto(rs.getObject("id", UUID.class), rs.getString("username"),
                        rs.getString("full_name"), UserSearchResultDto.Relationship.valueOf(rs.getString("relationship")),
                        rs.getObject("request_id", UUID.class)), userId, name, username);
    }

    public List<FriendRequestDto> findIncomingRequests(UUID userId, String name) {
        return jdbc.query("WITH viewer AS (SELECT ?::uuid AS id) SELECT " + REQUEST_COLUMNS + """
                FROM friend_requests r CROSS JOIN viewer v JOIN users u ON u.id = r.sender_id
                WHERE r.recipient_id = v.id AND r.status = 'PENDING' AND
                """ + ACTIVE_UNBLOCKED_USER + """
                AND strpos(lower(u.full_name), lower(?)) > 0
                ORDER BY r.created_at DESC, r.id
                """, RelationshipRepository::request, userId, filter(name));
    }

    /** Internal lookup: the service must authorize sender/recipient before exposing a result. */
    public Optional<FriendRequestDto> findRequest(UUID requestId) {
        return jdbc.query("SELECT " + REQUEST_COLUMNS + """
                FROM friend_requests r JOIN users u ON u.id = r.sender_id WHERE r.id = ?
                """, RelationshipRepository::request, requestId).stream().findFirst();
    }

    public Optional<FriendRequestDto> findPendingRequest(UUID first, UUID second) {
        return jdbc.query("SELECT " + REQUEST_COLUMNS + """
                FROM friend_requests r JOIN users u ON u.id = r.sender_id
                WHERE r.status = 'PENDING'
                  AND ((r.sender_id = ? AND r.recipient_id = ?) OR (r.sender_id = ? AND r.recipient_id = ?))
                """, RelationshipRepository::request, first, second, second, first).stream().findFirst();
    }

    public boolean areFriends(UUID first, UUID second) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM friendships
                WHERE user_low_id = LEAST(?::uuid, ?::uuid) AND user_high_id = GREATEST(?::uuid, ?::uuid))
                """, Boolean.class, first, second, first, second));
    }

    public boolean isBlocked(UUID first, UUID second) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM blocks
                WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?))
                """, Boolean.class, first, second, second, first));
    }

    public List<BlockedUserDto> findBlockedUsers(UUID userId) {
        return jdbc.query("""
                SELECT u.id, u.username, u.full_name, b.created_at
                FROM blocks b JOIN users u ON u.id = b.blocked_id
                WHERE b.blocker_id = ? AND u.status = 'ACTIVE'
                ORDER BY b.created_at DESC, u.id
                """, (rs, n) -> new BlockedUserDto(rs.getObject("id", UUID.class), rs.getString("username"),
                        rs.getString("full_name"), rs.getTimestamp("created_at").toInstant()), userId);
    }

    /** Returns zero for an existing UUID; the service must compare sender/recipient before treating it as a replay. */
    public int insertRequest(UUID requestId, UUID sender, UUID recipient, Instant createdAt) {
        lockPair(sender, recipient);
        return jdbc.update("""
                INSERT INTO friend_requests (id, sender_id, recipient_id, created_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (id) DO NOTHING
                """, requestId, sender, recipient, Timestamp.from(createdAt));
    }

    /** Returns zero if no matching PENDING request remains; never overwrites a resolved decision. */
    public int resolvePendingRequest(UUID requestId, UUID sender, UUID recipient, FriendRequestStatus decision, Instant now) {
        if (decision != FriendRequestStatus.ACCEPTED && decision != FriendRequestStatus.REJECTED) {
            throw new IllegalArgumentException("Expected ACCEPTED or REJECTED");
        }
        lockPair(sender, recipient);
        return jdbc.update("""
                UPDATE friend_requests SET status = ?, resolved_at = ?
                WHERE id = ? AND sender_id = ? AND recipient_id = ? AND status = 'PENDING'
                """, decision.name(), Timestamp.from(now), requestId, sender, recipient);
    }

    /** Sender withdrawal is distinct from cancellation caused by blocking. */
    public int withdrawPendingRequest(UUID requestId, UUID sender, UUID recipient, Instant now) {
        lockPair(sender, recipient);
        return jdbc.update("""
                UPDATE friend_requests SET status = 'CANCELLED', cancel_reason = 'SENDER_WITHDREW', resolved_at = ?
                WHERE id = ? AND sender_id = ? AND recipient_id = ? AND status = 'PENDING'
                """, Timestamp.from(now), requestId, sender, recipient);
    }

    public int insertFriendship(UUID first, UUID second) {
        lockPair(first, second);
        return jdbc.update("""
                INSERT INTO friendships (user_low_id, user_high_id)
                VALUES (LEAST(?::uuid, ?::uuid), GREATEST(?::uuid, ?::uuid)) ON CONFLICT DO NOTHING
                """, first, second, first, second);
    }

    public int deleteFriendship(UUID first, UUID second) {
        lockPair(first, second);
        return jdbc.update("""
                DELETE FROM friendships
                WHERE user_low_id = LEAST(?::uuid, ?::uuid) AND user_high_id = GREATEST(?::uuid, ?::uuid)
                """, first, second, first, second);
    }

    public int insertBlock(UUID blocker, UUID blocked) {
        lockPair(blocker, blocked);
        return jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?) ON CONFLICT DO NOTHING", blocker, blocked);
    }

    public int cancelPendingRequests(UUID first, UUID second, Instant now) {
        lockPair(first, second);
        return jdbc.update("""
                UPDATE friend_requests SET status = 'CANCELLED', cancel_reason = 'BLOCKED', resolved_at = ?
                WHERE status = 'PENDING'
                  AND ((sender_id = ? AND recipient_id = ?) OR (sender_id = ? AND recipient_id = ?))
                """, Timestamp.from(now), first, second, second, first);
    }

    public int deleteBlock(UUID blocker, UUID blocked) {
        lockPair(blocker, blocked);
        return jdbc.update("DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?", blocker, blocked);
    }

    private static String filter(String value) {
        return value == null ? "" : value.strip();
    }

    private static Contact contact(ResultSet rs, int row) throws SQLException {
        return new Contact(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("full_name"));
    }

    private static FriendRequestDto request(ResultSet rs, int row) throws SQLException {
        String reason = rs.getString("cancel_reason");
        Timestamp resolvedAt = rs.getTimestamp("resolved_at");
        return new FriendRequestDto(rs.getObject("id", UUID.class), rs.getObject("sender_id", UUID.class),
                rs.getObject("recipient_id", UUID.class), rs.getString("username"), rs.getString("full_name"),
                FriendRequestStatus.valueOf(rs.getString("status")),
                reason == null ? null : FriendRequestCancelReason.valueOf(reason),
                rs.getTimestamp("created_at").toInstant(), resolvedAt == null ? null : resolvedAt.toInstant());
    }
}
