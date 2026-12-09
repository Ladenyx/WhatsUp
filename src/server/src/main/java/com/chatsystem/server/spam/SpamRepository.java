package com.chatsystem.server.spam;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.api.ApiException;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL snapshot storage. All mutations run inside the caller transaction. */
@Repository
public class SpamRepository {
    private final JdbcTemplate jdbc;
    public SpamRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Stored(UUID reporterId, UUID targetId, UUID conversationId, String reason,
                         byte[] fingerprint, SpamReportReceiptDto receipt) {}

    public void lockRequest(UUID id) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 26))", rs -> {}, id.toString());
    }
    public boolean isTombstoned(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM spam_report_request_tombstones WHERE request_digest=?)",
                Boolean.class, CanonicalSpamReportEncoder.requestTombstoneDigest(id)));
    }
    public Optional<Stored> findForUpdate(UUID id) {
        return jdbc.query("SELECT * FROM spam_reports WHERE id=? FOR UPDATE", (rs, row) -> new Stored(
                rs.getObject("reporter_user_id", UUID.class), rs.getObject("reported_user_id", UUID.class),
                rs.getObject("conversation_id", UUID.class), rs.getString("reason"), rs.getBytes("request_fingerprint"),
                receipt(rs)), id).stream().findFirst();
    }
    private static SpamReportReceiptDto receipt(ResultSet rs) throws SQLException {
        Timestamp reviewed=rs.getTimestamp("reviewed_at");
        return new SpamReportReceiptDto(rs.getObject("id",UUID.class),rs.getTimestamp("received_at").toInstant(),
                SpamReviewStatus.valueOf(rs.getString("review_status")),rs.getObject("reviewed_by_user_id",UUID.class),
                reviewed == null ? null : reviewed.toInstant(), rs.getString("review_note"));
    }

    public void validateSource(UUID reporter, SubmitSpamReportRequest req) {
        var memberships=jdbc.query("""
                SELECT user_id FROM conversation_members WHERE conversation_id=? AND user_id IN (?,?)
                AND left_at IS NULL FOR SHARE
                """, (rs,row)->rs.getObject(1,UUID.class),req.conversationId(),reporter,req.reportedUserId());
        if (!memberships.contains(reporter) || !memberships.contains(req.reportedUserId())) {
            throw new ApiException(ErrorCode.NOT_CONVERSATION_MEMBER,"Không còn quyền báo cáo hội thoại này.");
        }
        for (var item:req.evidence()) {
            var source=jdbc.query("""
                    SELECT m.sender_user_id, m.created_at FROM messages m
                    WHERE m.id=? AND m.conversation_id=? AND m.recalled_at IS NULL
                    AND NOT EXISTS (SELECT 1 FROM message_deletions d WHERE d.message_id=m.id AND d.user_id=?)
                    FOR SHARE OF m
                    """, (rs,row)->Map.entry(rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant()),
                    item.sourceMessageId(),req.conversationId(),reporter);
            if (source.isEmpty() || !item.senderUserId().equals(source.getFirst().getKey())
                    || !item.messageCreatedAt().equals(source.getFirst().getValue())) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR,"Tin bằng chứng không còn hợp lệ. Hãy chuẩn bị lại báo cáo.");
            }
        }
    }
    public void insert(UUID reporter, SubmitSpamReportRequest req, byte[] fingerprint, Instant now) {
        jdbc.update("""
                INSERT INTO spam_reports(id,reporter_user_id,reported_user_id,conversation_id,reason,received_at,request_fingerprint)
                VALUES (?,?,?,?,?,?,?)
                """,req.id(),reporter,req.reportedUserId(),req.conversationId(),req.reason(),Timestamp.from(now),fingerprint);
        for (var item:req.evidence()) {
            jdbc.update("""
                    INSERT INTO spam_report_evidences(report_id,source_message_id,sender_user_id,message_created_at,
                        content_plain,is_selected,is_context,display_order) VALUES (?,?,?,?,?,?,?,?)
                    """,req.id(),item.sourceMessageId(),item.senderUserId(),Timestamp.from(item.messageCreatedAt()),
                    item.contentPlain(),item.selected(),item.context(),item.displayOrder());
        }
    }
    public void archive(UUID id, Instant now) {
        jdbc.update("""
                INSERT INTO spam_report_archives(received_on,reviewed_on,archived_on,review_status,
                    selected_count,context_count,overlap_count,evidence_count)
                SELECT (r.received_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
                    (r.reviewed_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
                    (?::timestamptz AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,r.review_status,
                    COUNT(*) FILTER(WHERE e.is_selected),COUNT(*) FILTER(WHERE e.is_context),
                    COUNT(*) FILTER(WHERE e.is_selected AND e.is_context),COUNT(*)
                FROM spam_reports r JOIN spam_report_evidences e ON e.report_id=r.id
                WHERE r.id=? GROUP BY r.id
                """,Timestamp.from(now),id);
        jdbc.update("INSERT INTO spam_report_request_tombstones(request_digest) VALUES (?) ON CONFLICT DO NOTHING",
                CanonicalSpamReportEncoder.requestTombstoneDigest(id));
        jdbc.update("DELETE FROM spam_reports WHERE id=?",id);
    }
}
