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
    private static final String SUMMARY_FROM="""
            FROM spam_reports r JOIN users reporter ON reporter.id=r.reporter_user_id
            JOIN users target ON target.id=r.reported_user_id
            """;
    private static final String SUMMARY_COLUMNS="""
            r.id,r.received_at,r.review_status,
            reporter.id AS r_id,reporter.username AS r_username,reporter.full_name AS r_full_name,
            reporter.role AS r_role,reporter.status AS r_status,
            target.id AS t_id,target.username AS t_username,target.full_name AS t_full_name,
            target.role AS t_role,target.status AS t_status
            """;
    private static SpamReportUserDto user(ResultSet rs,String prefix) throws SQLException {
        return new SpamReportUserDto(rs.getObject(prefix+"id",UUID.class),rs.getString(prefix+"username"),
                rs.getString(prefix+"full_name"),com.chatsystem.common.domain.UserRole.valueOf(rs.getString(prefix+"role")),
                com.chatsystem.common.domain.AccountStatus.valueOf(rs.getString(prefix+"status")));
    }
    private static AdminSpamReportListItemDto summary(ResultSet rs,int row) throws SQLException {
        return new AdminSpamReportListItemDto(rs.getObject("id",UUID.class),user(rs,"r_"),user(rs,"t_"),
                rs.getTimestamp("received_at").toInstant(),SpamReviewStatus.valueOf(rs.getString("review_status")));
    }
    public com.chatsystem.common.api.OffsetPage<AdminSpamReportListItemDto> list(SpamReportQuery query,Instant now) {
        StringBuilder filter=new StringBuilder(" WHERE r.received_at > ?");
        List<Object> params=new ArrayList<>();
        params.add(Timestamp.from(now.minus(Duration.ofDays(180))));
        if(query.fromInstant()!=null) {filter.append(" AND r.received_at>=?");params.add(Timestamp.from(query.fromInstant()));}
        if(query.untilInstant()!=null) {filter.append(" AND r.received_at<?");params.add(Timestamp.from(query.untilInstant()));}
        if(query.username()!=null && !query.username().isBlank()) {
            filter.append(" AND strpos(lower(target.username),?)>0");params.add(query.username());
        }
        if(query.status()!=null) {filter.append(" AND r.review_status=?");params.add(query.status().name());}
        Long total=jdbc.queryForObject("SELECT COUNT(*) "+SUMMARY_FROM+filter,Long.class,params.toArray());
        String sort=query.sortBy().equals("username")?"lower(target.username)":"r.received_at";
        params.add(query.size());params.add((long)query.page()*query.size());
        var rows=jdbc.query("SELECT "+SUMMARY_COLUMNS+SUMMARY_FROM+filter+" ORDER BY "+sort+" "+query.sortDir()
                +",r.id "+query.sortDir()+" LIMIT ? OFFSET ?",SpamRepository::summary,params.toArray());
        return com.chatsystem.common.api.OffsetPage.of(rows,query.page(),query.size(),total==null?0:total);
    }
    public AdminSpamReportDetailDto detail(Stored report) {
        UUID id=report.receipt().reportId();
        var summary=jdbc.query("SELECT "+SUMMARY_COLUMNS+SUMMARY_FROM+" WHERE r.id=?",SpamRepository::summary,id).getFirst();
        var evidence=jdbc.query("SELECT * FROM spam_report_evidences WHERE report_id=? ORDER BY display_order",(rs,row)->
                new SpamEvidenceItemDto(rs.getObject("source_message_id",UUID.class),rs.getObject("sender_user_id",UUID.class),
                        rs.getTimestamp("message_created_at").toInstant(),rs.getString("content_plain"),
                        rs.getBoolean("is_selected"),rs.getBoolean("is_context"),rs.getInt("display_order")),id);
        var senders=jdbc.query("""
                SELECT DISTINCT u.id,u.username,u.full_name,u.role,u.status FROM users u
                JOIN spam_report_evidences e ON e.sender_user_id=u.id WHERE e.report_id=?
                """,(rs,row)->user(rs,""),id);
        return new AdminSpamReportDetailDto(summary,report.conversationId(),report.reason(),evidence,report.receipt(),senders);
    }

    public SpamReportReceiptDto review(UUID id,UUID admin,String note,Instant now) {
        jdbc.update("""
                UPDATE spam_reports SET review_status='REVIEWED',reviewed_by_user_id=?,reviewed_at=?,review_note=?
                WHERE id=? AND review_status='PENDING' AND received_at > ?
                """,admin,Timestamp.from(now),note,id,Timestamp.from(now.minus(Duration.ofDays(180))));
        return findForUpdate(id).orElseThrow().receipt();
    }

    public List<UUID> expiredIds(Instant now) {
        return jdbc.query("SELECT id FROM spam_reports WHERE received_at<=? ORDER BY received_at,id LIMIT 100",
                (rs,row)->rs.getObject(1,UUID.class),Timestamp.from(now.minus(Duration.ofDays(180))));
    }
}
