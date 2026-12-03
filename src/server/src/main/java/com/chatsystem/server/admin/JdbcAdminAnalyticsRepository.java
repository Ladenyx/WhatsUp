package com.chatsystem.server.admin;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAdminAnalyticsRepository implements AdminAnalyticsRepository {
    private static final ZoneId VIETNAM_ZONE = AdminUserService.VIETNAM_ZONE;

    private final JdbcTemplate jdbcTemplate;

    public JdbcAdminAnalyticsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public long countUsers() {
        return queryCount("SELECT COUNT(*) FROM users");
    }

    @Override
    public long countGroups() {
        return queryCount("SELECT COUNT(*) FROM conversations WHERE type = 'GROUP'");
    }

    @Override
    public long countPendingSpamReports() {
        return queryCount("SELECT COUNT(*) FROM spam_reports WHERE review_status = 'PENDING'");
    }

    @Override
    public List<AdminRecentSpamReportDto> findRecentSpamReports(int limit) {
        return jdbcTemplate.query(
                """
                SELECT sr.id,
                       sr.reported_user_id,
                       reported.username AS reported_username,
                       sr.reporter_user_id,
                       reporter.username AS reporter_username,
                       sr.received_at,
                       sr.review_status
                FROM spam_reports sr
                JOIN users reported ON reported.id = sr.reported_user_id
                JOIN users reporter ON reporter.id = sr.reporter_user_id
                ORDER BY sr.received_at DESC, sr.id DESC
                LIMIT ?
                """,
                JdbcAdminAnalyticsRepository::mapRecentSpamReport,
                limit
        );
    }

    @Override
    public List<MonthlyCountPointDto> findMonthlyRegistrations(int year) {
        Timestamp start = Timestamp.from(yearStart(year));
        Timestamp end = Timestamp.from(yearStart(year + 1));
        Map<Integer, Long> counts = new HashMap<>();
        jdbcTemplate.query(
                """
                SELECT EXTRACT(MONTH FROM registered_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS month_num,
                       COUNT(*) AS total
                FROM account_registration_events
                WHERE registered_at >= ? AND registered_at < ?
                GROUP BY month_num
                """,
                rs -> {
                    counts.put(rs.getInt("month_num"), rs.getLong("total"));
                },
                start, end
        );
        return toTwelveMonths(year, counts);
    }

    @Override
    public List<MonthlyCountPointDto> findMonthlyActiveUsers(int year) {
        Timestamp start = Timestamp.from(yearStart(year));
        Timestamp end = Timestamp.from(yearStart(year + 1));
        Map<Integer, Long> counts = new HashMap<>();
        jdbcTemplate.query(
                """
                SELECT EXTRACT(MONTH FROM opened_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS month_num,
                       COUNT(DISTINCT account_key) AS total
                FROM app_open_events
                WHERE opened_at >= ? AND opened_at < ?
                GROUP BY month_num
                """,
                rs -> {
                    counts.put(rs.getInt("month_num"), rs.getLong("total"));
                },
                start, end
        );
        return toTwelveMonths(year, counts);
    }

    @Override
    public List<Integer> findAvailableRegistrationYears(int currentYear) {
        TreeSet<Integer> years = new TreeSet<>();
        years.add(currentYear);
        List<Integer> dbYears = jdbcTemplate.queryForList(
                """
                SELECT DISTINCT EXTRACT(YEAR FROM registered_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS y
                FROM account_registration_events
                ORDER BY y ASC
                """,
                Integer.class
        );
        years.addAll(dbYears);
        return List.copyOf(years);
    }

    @Override
    public OffsetPage<AdminRegistrationRowDto> findRegistrations(
            LocalDate from,
            LocalDate to,
            String name,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(sortBy, "sortBy");
        Objects.requireNonNull(sortDir, "sortDir");

        Timestamp start = Timestamp.from(from.atStartOfDay(VIETNAM_ZONE).toInstant());
        Timestamp end = Timestamp.from(to.plusDays(1).atStartOfDay(VIETNAM_ZONE).toInstant());

        StringBuilder fromWhere = new StringBuilder("""
                FROM account_registration_events r
                JOIN app_open_accounts a ON a.account_key = r.account_key
                LEFT JOIN users u ON u.id = a.user_id
                WHERE r.registered_at >= ? AND r.registered_at < ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);

        String trimmedName = name == null ? null : name.strip();
        if (trimmedName != null && !trimmedName.isEmpty()) {
            fromWhere.append(" AND u.full_name IS NOT NULL AND lower(u.full_name) LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(trimmedName.toLowerCase(Locale.ROOT)) + "%");
        }

        Long totalCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) " + fromWhere,
                Long.class,
                params.toArray()
        );
        long totalItems = totalCount == null ? 0L : totalCount;

        List<Object> rowParams = new ArrayList<>(params);
        rowParams.add(size);
        rowParams.add((long) page * size);

        List<AdminRegistrationRowDto> items = jdbcTemplate.query(
                """
                SELECT r.account_key,
                       a.user_id,
                       u.username,
                       u.full_name,
                       u.email,
                       u.status,
                       r.registered_at
                """
                        + fromWhere
                        + " ORDER BY " + orderClause(sortBy, sortDir)
                        + " LIMIT ? OFFSET ?",
                JdbcAdminAnalyticsRepository::mapRegistrationRow,
                rowParams.toArray()
        );
        return OffsetPage.of(items, page, size, totalItems);
    }

    private long queryCount(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private static Instant yearStart(int year) {
        return LocalDate.of(year, 1, 1).atStartOfDay(VIETNAM_ZONE).toInstant();
    }

    private static List<MonthlyCountPointDto> toTwelveMonths(int year, Map<Integer, Long> counts) {
        List<MonthlyCountPointDto> points = new ArrayList<>(MonthlyCountPointDto.MONTHS_IN_YEAR);
        for (int month = 1; month <= MonthlyCountPointDto.MONTHS_IN_YEAR; month++) {
            points.add(new MonthlyCountPointDto(year, month, counts.getOrDefault(month, 0L)));
        }
        return List.copyOf(points);
    }

    private static String orderClause(AdminUserSortField sortBy, SortDirection sortDir) {
        String direction = sortDir == SortDirection.DESC ? "DESC" : "ASC";
        return switch (sortBy) {
            case FULL_NAME -> "lower(COALESCE(u.full_name, '')) " + direction + ", r.account_key ASC";
            case CREATED_AT -> "r.registered_at " + direction + ", r.account_key ASC";
        };
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static AdminRecentSpamReportDto mapRecentSpamReport(ResultSet rs, int rowNum) throws SQLException {
        return new AdminRecentSpamReportDto(
                rs.getObject("id", UUID.class),
                rs.getObject("reported_user_id", UUID.class),
                rs.getString("reported_username"),
                rs.getObject("reporter_user_id", UUID.class),
                rs.getString("reporter_username"),
                rs.getTimestamp("received_at").toInstant(),
                SpamReviewStatus.valueOf(rs.getString("review_status"))
        );
    }

    private static AdminRegistrationRowDto mapRegistrationRow(ResultSet rs, int rowNum) throws SQLException {
        String statusRaw = rs.getString("status");
        return new AdminRegistrationRowDto(
                rs.getObject("account_key", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getString("email"),
                statusRaw == null ? null : AccountStatus.valueOf(statusRaw),
                rs.getTimestamp("registered_at").toInstant()
        );
    }
}
