package com.chatsystem.server.admin;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAdminLoginLogRepository implements AdminLoginLogRepository {
    private static final String BASE_SELECT = """
            SELECT l.id,
                   l.user_id,
                   u.username,
                   u.full_name,
                   l.login_at,
                   l.session_scope
            FROM login_logs l
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcAdminLoginLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public CursorPage<AdminLoginHistoryItemDto> findByUserId(UUID userId, int limit, LoginLogCursor cursor) {
        Objects.requireNonNull(userId, "userId");
        return queryPage(
                "JOIN users u ON u.id = l.user_id",
                "l.user_id = ?",
                userId,
                limit,
                cursor
        );
    }

    @Override
    public CursorPage<AdminLoginHistoryItemDto> findAll(int limit, LoginLogCursor cursor) {
        return queryPage(
                "LEFT JOIN users u ON u.id = l.user_id",
                null,
                null,
                limit,
                cursor
        );
    }

    private CursorPage<AdminLoginHistoryItemDto> queryPage(
            String joinClause,
            String basePredicate,
            UUID userIdParam,
            int limit,
            LoginLogCursor cursor
    ) {
        List<String> predicates = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (basePredicate != null) {
            predicates.add(basePredicate);
            params.add(userIdParam);
        }
        if (cursor != null) {
            predicates.add("(l.login_at, l.id) < (?, ?)");
            params.add(Timestamp.from(cursor.loggedInAt()));
            params.add(cursor.id());
        }
        String whereClause = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
        params.add(limit + 1);

        List<AdminLoginHistoryItemDto> rows = jdbcTemplate.query(
                BASE_SELECT
                        + joinClause
                        + whereClause
                        + " ORDER BY l.login_at DESC, l.id DESC LIMIT ?",
                JdbcAdminLoginLogRepository::mapRow,
                params.toArray()
        );
        boolean hasMore = rows.size() > limit;
        List<AdminLoginHistoryItemDto> pageItems = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = null;
        if (hasMore && !pageItems.isEmpty()) {
            AdminLoginHistoryItemDto last = pageItems.getLast();
            nextCursor = new LoginLogCursor(last.loggedInAt(), last.id()).encode();
        }
        return new CursorPage<>(pageItems, nextCursor, hasMore);
    }

    private static AdminLoginHistoryItemDto mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminLoginHistoryItemDto(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getTimestamp("login_at").toInstant(),
                SessionScope.valueOf(rs.getString("session_scope"))
        );
    }
}
