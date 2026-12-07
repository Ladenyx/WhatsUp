package com.chatsystem.server.messaging;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.server.api.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL storage for direct conversations. All writes are called inside service transactions. */
@Repository
public class ConversationRepository {
    private final JdbcTemplate jdbc;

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
        var peers = jdbc.query("""
                SELECT other.user_id FROM conversations c
                JOIN conversation_members own ON own.conversation_id=c.id AND own.user_id=? AND own.left_at IS NULL
                JOIN conversation_members other ON other.conversation_id=c.id AND other.user_id<>? AND other.left_at IS NULL
                WHERE c.id=? AND c.type='DIRECT' AND c.closed_at IS NULL
                """, (rs, n) -> rs.getObject(1, UUID.class), user, user, conversation);
        if (peers.size() != 1) throw new ApiException(ErrorCode.NOT_CONVERSATION_MEMBER,
                "Bạn không có quyền truy cập hội thoại riêng này.");
        return peers.getFirst();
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
                SELECT c.id,c.created_at,peer.id peer_id,peer.full_name,
                       last_msg.content_plain,last_msg.created_at last_at
                FROM conversations c
                JOIN conversation_members own ON own.conversation_id=c.id AND own.user_id=? AND own.left_at IS NULL
                JOIN conversation_members other ON other.conversation_id=c.id AND other.user_id<>? AND other.left_at IS NULL
                JOIN users peer ON peer.id=other.user_id
                LEFT JOIN LATERAL (
                    SELECT m.created_at,m.content_plain FROM messages m
                    WHERE m.conversation_id=c.id AND NOT EXISTS (
                        SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                    ORDER BY m.created_at DESC,m.id DESC LIMIT 1
                ) last_msg ON true
                WHERE c.type='DIRECT' AND c.closed_at IS NULL
                """ + boundary + " ORDER BY COALESCE(last_msg.created_at,c.created_at) DESC,c.id DESC LIMIT ?",
                (rs,n) -> new ConversationSummaryDto(rs.getObject("id",UUID.class), ConversationType.DIRECT,
                        rs.getString("full_name"), rs.getObject("peer_id",UUID.class), PresenceStatus.OFFLINE,
                        false,0,2,rs.getString("content_plain"), instant(rs,"last_at"),instant(rs,"created_at"),null),
                args.toArray());
        boolean more = rows.size()>limit;
        var items = more ? rows.subList(0,limit) : rows;
        var last = items.isEmpty() ? null : items.getLast();
        String next = more ? new MessageCursor(last.lastMessageAt()==null ? last.createdAt() : last.lastMessageAt(),
                last.id()).encode() : null;
        return new CursorPage<>(items,next,more);
    }

    public MessageWindowResponse history(UUID user, UUID conversation, int limit, MessageCursor cursor) {
        List<Object> args = new ArrayList<>(List.of(conversation,user));
        String boundary="";
        if (cursor != null) {
            boundary=" AND (m.created_at,m.id) < (?,?)";
            args.add(Timestamp.from(cursor.time()));args.add(cursor.id());
        }
        args.add(limit+1);
        var rows = jdbc.query("""
                SELECT m.* FROM messages m WHERE m.conversation_id=? AND NOT EXISTS (
                    SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                """ + boundary + " ORDER BY m.created_at DESC,m.id DESC LIMIT ?", ConversationRepository::message, args.toArray());
        boolean more=rows.size()>limit;
        var items=new ArrayList<>(more ? rows.subList(0,limit) : rows);
        String next=more ? new MessageCursor(items.getLast().createdAt(),items.getLast().id()).encode() : null;
        Collections.reverse(items);
        return new MessageWindowResponse(items,next,more,null,false,null);
    }

    public MessageDto findMessage(UUID id) {
        var rows=jdbc.query("SELECT * FROM messages WHERE id=?",ConversationRepository::message,id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public MessageDto insertMessage(UUID sender, SendMessageRequest request) {
        return jdbc.queryForObject("""
                INSERT INTO messages(id,conversation_id,sender_user_id,content_plain) VALUES (?,?,?,?) RETURNING *
                """, ConversationRepository::message,request.messageId(),request.conversationId(),sender,request.contentPlain());
    }

    public void recordSend(MessageDto message, UUID peer) {
        jdbc.queryForList("SELECT record_message_send(?,?,?,NULL,?)",message.id(),message.senderUserId(),peer,
                Timestamp.from(message.createdAt()));
    }

    private static Instant instant(ResultSet rs,String column) throws SQLException {
        var value=rs.getTimestamp(column);return value==null ? null : value.toInstant();
    }

    private static MessageDto message(ResultSet rs,int n) throws SQLException {
        var recalled=instant(rs,"recalled_at");
        return new MessageDto(rs.getObject("id",UUID.class),rs.getObject("conversation_id",UUID.class),
                rs.getObject("sender_user_id",UUID.class),instant(rs,"created_at"),rs.getString("content_plain"),
                null,null,recalled,recalled==null ? MessageDeliveryState.STORED : MessageDeliveryState.RECALLED);
    }
}
