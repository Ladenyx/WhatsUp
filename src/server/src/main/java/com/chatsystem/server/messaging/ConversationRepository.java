package com.chatsystem.server.messaging;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.messaging.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import com.chatsystem.server.api.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL storage for direct and encrypted group conversations. All writes are called inside service transactions. */
@Repository
public class ConversationRepository {
    private final JdbcTemplate jdbc;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ConversationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lockPair(UUID first, UUID second) {
        jdbc.queryForList("""
                SELECT pg_advisory_xact_lock(hashtextextended(
                    'rel:' || LEAST(?::uuid, ?::uuid)::text || ':' || GREATEST(?::uuid, ?::uuid)::text, 0))
                """, first, second, first, second);
    }

    public void lockMessage(UUID id) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('msg:' || ?::text, 0))", id);
    }

    public UUID activePeer(UUID id, String username) {
        var ids = jdbc.query("""
                SELECT id FROM users WHERE status = 'ACTIVE' AND
                ((?::uuid IS NOT NULL AND id = ?::uuid) OR
                 (?::uuid IS NULL AND lower(username) = lower(?))) FOR KEY SHARE
                """, (rs, n) -> rs.getObject(1, UUID.class), id, id, id, username);
        if (ids.isEmpty()) throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản đang hoạt động.");
        return ids.getFirst();
    }

    public boolean isBlocked(UUID first, UUID second) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM blocks WHERE
                    (blocker_id = ? AND blocked_id = ?) OR
                    (blocker_id = ? AND blocked_id = ?))
                """, Boolean.class, first, second, second, first));
    }

    public UUID requireDirectPeer(UUID conversation, UUID user) {
        return findDirectPeer(conversation, user).orElseThrow(() -> new ApiException(
                ErrorCode.NOT_CONVERSATION_MEMBER, "Bạn không có quyền truy cập hội thoại riêng này."));
    }

    public Optional<UUID> findDirectPeer(UUID conversation, UUID user) {
        var peers = jdbc.query("""
                SELECT other.user_id FROM conversations c
                JOIN conversation_members own ON own.conversation_id=c.id AND own.user_id=? AND own.left_at IS NULL
                JOIN conversation_members other ON other.conversation_id=c.id AND other.user_id<>? AND other.left_at IS NULL
                WHERE c.id=? AND c.type='DIRECT' AND c.closed_at IS NULL
                """, (rs, n) -> rs.getObject(1, UUID.class), user, user, conversation);
        return peers.size() == 1 ? Optional.of(peers.getFirst()) : Optional.empty();
    }

    public UUID findOrCreateDirect(UUID user, UUID peer) {
        var ids = jdbc.query("""
                SELECT c.id FROM conversations c
                JOIN conversation_members a ON a.conversation_id=c.id AND a.user_id=? AND a.left_at IS NULL
                JOIN conversation_members b ON b.conversation_id=c.id AND b.user_id=? AND b.left_at IS NULL
                WHERE c.type='DIRECT' AND c.closed_at IS NULL ORDER BY c.created_at,c.id LIMIT 1
                """, (rs, n) -> rs.getObject(1, UUID.class), user, peer);
        if (!ids.isEmpty()) return ids.getFirst();
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO conversations(id,type,created_by_user_id) VALUES (?,'DIRECT',?)", id, user);
        jdbc.update("INSERT INTO conversation_members(conversation_id,user_id) VALUES (?,?),(?,?)", id,user,id,peer);
        return id;
    }

    public CursorPage<ConversationSummaryDto> list(UUID user, int limit, MessageCursor cursor) {
        List<Object> args = new ArrayList<>(List.of(user, user, user));
        String boundary = "";
        if (cursor != null) {
            boundary = " AND (COALESCE(last_msg.created_at,c.created_at),c.id) < (?,?)";
            args.add(Timestamp.from(cursor.time())); args.add(cursor.id());
        }
        args.add(limit+1);
        var rows = jdbc.query("""
                SELECT c.id,c.type,c.group_name,c.created_at,peer.id peer_id,peer.full_name,
                       last_msg.content_plain,last_msg.created_at last_at,member_count.total member_count,
                       (SELECT count(*) FROM messages m
                        WHERE m.conversation_id=c.id AND m.sender_user_id<>own.user_id
                          AND m.recalled_at IS NULL AND m.created_at>=own.joined_at
                          AND NOT EXISTS (SELECT FROM message_deletions d
                                          WHERE d.message_id=m.id AND d.user_id=own.user_id)
                          AND (r.last_read_at IS NULL OR (m.created_at,m.id) >
                               (r.last_read_at,r.last_read_message_id))) unread_count
                FROM conversations c
                JOIN conversation_members own ON own.conversation_id=c.id AND own.user_id=? AND own.left_at IS NULL
                LEFT JOIN conversation_receipt_states r
                    ON r.conversation_id=c.id AND r.user_id=own.user_id
                LEFT JOIN LATERAL (
                    SELECT u.id,u.full_name FROM conversation_members m JOIN users u ON u.id=m.user_id
                    WHERE m.conversation_id=c.id AND m.user_id<>? AND m.left_at IS NULL AND c.type='DIRECT'
                    ORDER BY u.id LIMIT 1
                ) peer ON true
                LEFT JOIN LATERAL (
                    SELECT m.created_at,m.content_plain FROM messages m
                    WHERE m.conversation_id=c.id AND NOT EXISTS (
                        SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                    ORDER BY m.created_at DESC,m.id DESC LIMIT 1
                ) last_msg ON true
                JOIN LATERAL (SELECT count(*) total FROM conversation_members m
                              WHERE m.conversation_id=c.id AND m.left_at IS NULL) member_count ON true
                WHERE c.closed_at IS NULL AND (c.type='GROUP' OR peer.id IS NOT NULL)
                """ + boundary + " ORDER BY COALESCE(last_msg.created_at,c.created_at) DESC,c.id DESC LIMIT ?",
                (rs,n) -> {
                    boolean group = "GROUP".equals(rs.getString("type"));
                    return new ConversationSummaryDto(rs.getObject("id",UUID.class),
                            group ? ConversationType.GROUP : ConversationType.DIRECT,
                            rs.getString(group ? "group_name" : "full_name"),rs.getObject("peer_id",UUID.class),
                            group ? null : PresenceStatus.OFFLINE,group,rs.getInt("unread_count"),rs.getInt("member_count"),
                            rs.getString("content_plain"),instant(rs,"last_at"),instant(rs,"created_at"),null);
                }, args.toArray());
        boolean more = rows.size()>limit;
        var items = more ? rows.subList(0,limit) : rows;
        var last = items.isEmpty() ? null : items.getLast();
        String next = more ? new MessageCursor(last.lastMessageAt()==null ? last.createdAt() : last.lastMessageAt(),
                last.id()).encode() : null;
        return new CursorPage<>(items,next,more);
    }

    private static final String VIEWER_MESSAGE = """
            SELECT m.*, CASE
                WHEN m.recalled_at IS NOT NULL THEN 'RECALLED'
                WHEN m.sender_user_id=? THEN (
                    SELECT CASE
                        WHEN bool_or((r.last_read_at,r.last_read_message_id)>=(m.created_at,m.id)) THEN 'READ'
                        WHEN bool_or((r.last_delivered_at,r.last_delivered_message_id)>=(m.created_at,m.id)) THEN 'DELIVERED'
                        ELSE 'STORED' END
                    FROM conversation_receipt_states r
                    JOIN conversation_members other USING (conversation_id,user_id)
                    WHERE r.conversation_id=m.conversation_id AND other.user_id<>m.sender_user_id
                      AND other.left_at IS NULL
                ) ELSE 'STORED' END AS delivery_state
            FROM messages m
            """;

    public UUID markDelivered(UUID conversationId, UUID userId, List<UUID> messageIds) {
        if (messageIds.isEmpty()) return null;
        List<Object> args = new ArrayList<>(List.of(userId, conversationId));
        args.addAll(messageIds);
        var advanced = jdbc.query("""
                INSERT INTO conversation_receipt_states AS r
                    (conversation_id,user_id,last_delivered_at,last_delivered_message_id)
                SELECT m.conversation_id,own.user_id,m.created_at,m.id FROM messages m
                JOIN conversation_members own ON own.conversation_id=m.conversation_id AND own.user_id=?
                WHERE m.conversation_id=? AND own.left_at IS NULL AND m.sender_user_id<>own.user_id
                  AND m.created_at>=own.joined_at AND m.recalled_at IS NULL
                  AND NOT EXISTS (SELECT FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=own.user_id)
                  AND m.id IN (%s)
                ORDER BY m.created_at DESC,m.id DESC LIMIT 1
                ON CONFLICT (conversation_id,user_id) DO UPDATE SET
                    last_delivered_at=excluded.last_delivered_at,
                    last_delivered_message_id=excluded.last_delivered_message_id
                WHERE r.last_delivered_at IS NULL OR (r.last_delivered_at,r.last_delivered_message_id)
                    < (excluded.last_delivered_at,excluded.last_delivered_message_id)
                RETURNING last_delivered_message_id
                """.formatted(placeholders(messageIds.size())), (rs, n) -> rs.getObject(1, UUID.class), args.toArray());
        return advanced.isEmpty() ? null : advanced.getFirst();
    }

    public boolean markRead(UUID conversationId, UUID userId, UUID upToMessageId) {
        // Delivery may already be ahead of this read. Both writes share the service transaction.
        markDelivered(conversationId, userId, List.of(upToMessageId));
        return jdbc.update("""
                UPDATE conversation_receipt_states r SET last_read_at=m.created_at,last_read_message_id=m.id
                FROM messages m JOIN conversation_members own ON own.conversation_id=m.conversation_id
                WHERE r.conversation_id=? AND r.user_id=? AND m.id=? AND m.conversation_id=r.conversation_id
                  AND own.user_id=r.user_id AND own.left_at IS NULL AND m.sender_user_id<>own.user_id
                  AND m.created_at>=own.joined_at AND m.recalled_at IS NULL
                  AND NOT EXISTS (SELECT FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=own.user_id)
                  AND (r.last_read_at IS NULL OR (r.last_read_at,r.last_read_message_id)<(m.created_at,m.id))
                """, conversationId, userId, upToMessageId) > 0;
    }

    public MessageWindowResponse history(UUID user, UUID conversation, int limit, MessageCursor cursor) {
        var rows = fetchMessages(user, conversation, limit + 1, cursor, false);
        boolean more = rows.size() > limit;
        var items = new ArrayList<>(more ? rows.subList(0, limit) : rows);
        Collections.reverse(items);
        boolean newer = cursor != null && !items.isEmpty()
                && hasMessagesBeyond(user, conversation, items.getLast(), true);
        return window(user, items, more, newer, null);
    }

    public MessageWindowResponse newerHistory(UUID user, UUID conversation, int limit, MessageCursor cursor) {
        var rows = fetchMessages(user, conversation, limit + 1, cursor, true);
        boolean more = rows.size() > limit;
        var items = more ? rows.subList(0, limit) : rows;
        boolean older = !items.isEmpty() && hasMessagesBeyond(user, conversation, items.getFirst(), false);
        return window(user, items, older, more, null);
    }

    public MessageWindowResponse aroundMessage(UUID user, UUID conversation, int limit, UUID messageId) {
        var anchors = jdbc.query(VIEWER_MESSAGE + """
                WHERE m.id=? AND m.conversation_id=? AND m.recalled_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                """, ConversationRepository::message, user, messageId, conversation, user);
        if (anchors.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Tin nhắn không còn được phép xem.");
        }
        var anchor = anchors.getFirst();
        var boundary = new MessageCursor(anchor.createdAt(), anchor.id());
        int olderCount = limit / 2;
        int newerCount = limit - olderCount - 1;
        var older = fetchMessages(user, conversation, olderCount + 1, boundary, false);
        var newer = fetchMessages(user, conversation, newerCount + 1, boundary, true);
        var items = new ArrayList<>(older.subList(0, Math.min(older.size(), olderCount)));
        Collections.reverse(items);
        items.add(anchor);
        items.addAll(newer.subList(0, Math.min(newer.size(), newerCount)));
        return window(user, items, older.size() > olderCount, newer.size() > newerCount, messageId);
    }

    private List<MessageDto> fetchMessages(UUID user, UUID conversation, int count,
            MessageCursor cursor, boolean newer) {
        List<Object> args = new ArrayList<>(List.of(user, conversation, user));
        String boundary = "";
        if (cursor != null) {
            boundary = " AND (m.created_at,m.id) " + (newer ? ">" : "<") + " (?,?)";
            args.add(Timestamp.from(cursor.time()));
            args.add(cursor.id());
        }
        args.add(count);
        String order = newer ? " ASC" : " DESC";
        return jdbc.query(VIEWER_MESSAGE + """
                WHERE m.conversation_id=? AND NOT EXISTS (
                    SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                """ + boundary + " ORDER BY m.created_at" + order + ",m.id" + order + " LIMIT ?",
                ConversationRepository::message, args.toArray());
    }

    private boolean hasMessagesBeyond(UUID user, UUID conversation, MessageDto boundary, boolean newer) {
        return !fetchMessages(user, conversation, 1,
                new MessageCursor(boundary.createdAt(), boundary.id()), newer).isEmpty();
    }

    private MessageWindowResponse window(UUID viewer, List<MessageDto> items, boolean older, boolean newer, UUID anchor) {
        String before = older && !items.isEmpty()
                ? new MessageCursor(items.getFirst().createdAt(), items.getFirst().id()).encode() : null;
        String after = newer && !items.isEmpty()
                ? new MessageCursor(items.getLast().createdAt(), items.getLast().id()).encode() : null;
        var reactions = reactionsFor(items.stream().filter(item -> item.recalledAt() == null)
                .map(MessageDto::id).toList());
        var decorated = items.stream().map(item -> reactions.containsKey(item.id())
                ? item.withReactions(MessageReactionEventDto.summarize(reactions.get(item.id()), viewer))
                : item).toList();
        return new MessageWindowResponse(decorated, before, older, after, newer, anchor);
    }

    private Map<UUID, Map<UUID, String>> reactionsFor(List<UUID> messageIds) {
        if (messageIds.isEmpty()) return Map.of();
        Map<UUID, Map<UUID, String>> result = new HashMap<>();
        jdbc.query("SELECT message_id,user_id,emoji FROM message_reactions WHERE message_id IN ("
                + placeholders(messageIds.size()) + ")", rs -> {
                    var id = rs.getObject("message_id", UUID.class);
                    result.computeIfAbsent(id, ignored -> new HashMap<>())
                            .put(rs.getObject("user_id", UUID.class), rs.getString("emoji"));
                }, messageIds.toArray());
        return result;
    }

    public Map<UUID, String> toggleReaction(UUID user, UUID conversation, UUID message, String emoji) {
        if (emoji != null && !emoji.isBlank() && !ToggleReactionRequest.EMOJIS.contains(emoji)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cảm xúc không hợp lệ.");
        }
        // Serialize toggles with each other and with recall before reading the current reaction.
        var visible = jdbc.queryForList("""
                SELECT id FROM messages m WHERE id=? AND conversation_id=? AND recalled_at IS NULL
                  AND NOT EXISTS (SELECT FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                FOR UPDATE
                """, UUID.class, message, conversation, user);
        if (visible.isEmpty()) throw new ApiException(ErrorCode.NOT_FOUND, "Tin nhắn không còn khả dụng.");

        if (emoji == null || emoji.isBlank()) {
            jdbc.update("DELETE FROM message_reactions WHERE message_id=? AND user_id=?", message, user);
        } else if (jdbc.update("DELETE FROM message_reactions WHERE message_id=? AND user_id=? AND emoji=?",
                message, user, emoji) == 0) {
            jdbc.update("""
                    INSERT INTO message_reactions(message_id,user_id,emoji) VALUES (?,?,?)
                    ON CONFLICT (message_id,user_id) DO UPDATE SET emoji=excluded.emoji,created_at=CURRENT_TIMESTAMP
                    """, message, user, emoji);
        }
        return reactionsFor(List.of(message)).getOrDefault(message, Map.of());
    }

    public boolean messageIdsBelongTo(UUID conversation, Set<UUID> messageIds) {
        List<Object> args = new ArrayList<>();
        args.add(conversation);
        args.addAll(messageIds);
        Integer count = jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id=? AND id IN ("
                + placeholders(messageIds.size()) + ")", Integer.class, args.toArray());
        return count != null && count == messageIds.size();
    }

    public void deleteForSelf(UUID user, UUID conversation, Set<UUID> messageIds) {
        List<Object> args = new ArrayList<>(List.of(user, conversation));
        args.addAll(messageIds);
        jdbc.update("""
                INSERT INTO message_deletions(message_id,user_id)
                SELECT id,? FROM messages WHERE conversation_id=? AND id IN (
                """ + placeholders(messageIds.size()) + ") ON CONFLICT DO NOTHING", args.toArray());
    }

    public void clearHistory(UUID user, UUID conversation, MessageCursor through) {
        jdbc.update("""
                INSERT INTO message_deletions(message_id,user_id)
                SELECT id,? FROM messages WHERE conversation_id=? AND (created_at,id) <= (?,?)
                ON CONFLICT DO NOTHING
                """, user, conversation, Timestamp.from(through.time()), through.id());
    }

    public CursorPage<MessageSearchHitDto> search(UUID user, UUID conversation, String query,
            int limit, MessageCursor cursor) {
        List<Object> args = new ArrayList<>(List.of(query, user, query));
        String scope = "";
        if (conversation != null) {
            scope = " AND m.conversation_id=?";
            args.add(conversation);
        }
        if (cursor != null) {
            scope += " AND (m.created_at,m.id) < (?,?)";
            args.add(Timestamp.from(cursor.time()));
            args.add(cursor.id());
        }
        args.add(limit + 1);
        var rows = jdbc.query("""
                SELECT m.id,m.conversation_id,m.sender_user_id,m.created_at,
                       substring(m.content_plain FROM greatest(1,strpos(lower(m.content_plain),lower(?))-40) FOR 180) snippet
                FROM messages m
                JOIN conversations c ON c.id=m.conversation_id AND c.type='DIRECT' AND c.closed_at IS NULL
                JOIN conversation_members own ON own.conversation_id=c.id AND own.user_id=? AND own.left_at IS NULL
                WHERE m.recalled_at IS NULL AND strpos(lower(m.content_plain),lower(?))>0
                AND NOT EXISTS (SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=own.user_id)
                """ + scope + " ORDER BY m.created_at DESC,m.id DESC LIMIT ?",
                (rs, n) -> new MessageSearchHitDto(rs.getObject("id", UUID.class),
                        rs.getObject("conversation_id", UUID.class), rs.getObject("sender_user_id", UUID.class),
                        instant(rs, "created_at"), rs.getString("snippet")), args.toArray());
        boolean more = rows.size() > limit;
        var items = more ? rows.subList(0, limit) : rows;
        var last = items.isEmpty() ? null : items.getLast();
        String next = more ? new MessageCursor(last.createdAt(), last.messageId()).encode() : null;
        return new CursorPage<>(items, next, more);
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    public MessageDto findMessage(UUID id) {
        return findMessage(id, null);
    }

    public MessageDto findMessage(UUID id, UUID viewerUserId) {
        var rows = jdbc.query(VIEWER_MESSAGE + " WHERE m.id=?", ConversationRepository::message, viewerUserId, id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public boolean isGroup(UUID conversation) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM conversations WHERE id=? AND type='GROUP')", Boolean.class, conversation));
    }

    public void requireGroupMember(UUID conversation, UUID user) {
        jdbc.queryForList("SELECT id FROM conversations WHERE id=? FOR UPDATE", conversation);
        if (!isCurrentGroupMember(conversation, user)) throw new ApiException(ErrorCode.NOT_CONVERSATION_MEMBER, "Bạn không còn trong nhóm.");
    }

    public boolean isCurrentGroupMember(UUID conversation, UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM conversations c JOIN conversation_members m ON m.conversation_id=c.id
                WHERE c.id=? AND c.type='GROUP' AND c.closed_at IS NULL AND m.user_id=? AND m.left_at IS NULL)
                """, Boolean.class, conversation, user));
    }

    public List<UUID> groupMembers(UUID conversation) {
        return jdbc.query("SELECT user_id FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                (rs, n) -> rs.getObject(1, UUID.class), conversation);
    }

    public void requireCurrentEpoch(UUID conversation, UUID user, UUID device, UUID epoch) {
        boolean allowed = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM e2ee_group_key_epochs e
                JOIN e2ee_group_key_envelopes k ON k.epoch_id=e.id JOIN e2ee_devices d ON d.id=k.recipient_device_id
                WHERE e.conversation_id=? AND e.id=? AND e.retired_at IS NULL
                AND d.id=? AND d.user_id=? AND d.trusted_at IS NOT NULL AND d.revoked_at IS NULL)
                """, Boolean.class, conversation, epoch, device, user));
        if (!allowed) throw new ApiException(ErrorCode.E2EE_EPOCH_STALE, "Khóa nhóm đã thay đổi hoặc thiết bị đang chờ khóa.");
    }

    public MessageDto insertMessage(UUID sender, SendMessageRequest request) {
        byte[] cipher = request.contentCipher() == null ? null : Base64.getDecoder().decode(request.contentCipher());
        return jdbc.queryForObject("""
                INSERT INTO messages(id,conversation_id,sender_user_id,content_plain,content_cipher,crypto_metadata)
                VALUES (?,?,?,?,?,?::jsonb) RETURNING *, 'STORED' AS delivery_state
                """, ConversationRepository::message, request.messageId(), request.conversationId(), sender,
                request.contentPlain(), cipher, request.cryptoMetadata() == null ? null : JSON.writeValueAsString(request.cryptoMetadata()));
    }

    public void recordSend(MessageDto message, UUID peer) {
        jdbc.queryForList("SELECT record_message_send(?,?,?,NULL,?)",message.id(),message.senderUserId(),peer,
                Timestamp.from(message.createdAt()));
    }

    public void recordGroupSend(MessageDto message) {
        jdbc.queryForList("SELECT record_message_send(?,?,NULL,?,?)",message.id(),message.senderUserId(),message.conversationId(),
                Timestamp.from(message.createdAt()));
    }

    private static Instant instant(ResultSet rs,String column) throws SQLException {
        var value=rs.getTimestamp(column);return value==null ? null : value.toInstant();
    }

    private static MessageDto message(ResultSet rs,int n) throws SQLException {
        var recalled=instant(rs,"recalled_at");
        return new MessageDto(rs.getObject("id",UUID.class),rs.getObject("conversation_id",UUID.class),
                rs.getObject("sender_user_id",UUID.class),instant(rs,"created_at"),rs.getString("content_plain"),
                rs.getBytes("content_cipher") == null ? null : Base64.getEncoder().encodeToString(rs.getBytes("content_cipher")),
                rs.getString("crypto_metadata") == null ? null : JSON.readValue(rs.getString("crypto_metadata"), new TypeReference<Map<String,Object>>() {}),
                recalled, MessageDeliveryState.valueOf(rs.getString("delivery_state")));
    }
}
