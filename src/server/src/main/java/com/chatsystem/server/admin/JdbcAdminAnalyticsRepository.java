package com.chatsystem.server.admin;

import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkRowDto;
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

    private static final String FRIEND_NETWORK_CTE = """
            WITH active_users AS (
                SELECT id, username, full_name, created_at
                FROM users
                WHERE status <> 'DELETED'
            ),
            valid_edges AS (
                SELECT f.user_low_id AS u1, f.user_high_id AS u2
                FROM friendships f
                JOIN active_users a1 ON a1.id = f.user_low_id
                JOIN active_users a2 ON a2.id = f.user_high_id
                WHERE NOT EXISTS (
                    SELECT 1 FROM blocks b
                    WHERE (b.blocker_id = f.user_low_id AND b.blocked_id = f.user_high_id)
                       OR (b.blocker_id = f.user_high_id AND b.blocked_id = f.user_low_id)
                )
            ),
            directed_edges AS (
                SELECT u1 AS user_id, u2 AS peer_id FROM valid_edges
                UNION ALL
                SELECT u2 AS user_id, u1 AS peer_id FROM valid_edges
            ),
            direct_counts AS (
                SELECT user_id, COUNT(*)::int AS direct_friends
                FROM directed_edges
                GROUP BY user_id
            ),
            extended_counts AS (
                SELECT hop.user_id, COUNT(DISTINCT hop.peer_id)::int AS extended_friends
                FROM (
                    SELECT user_id, peer_id FROM directed_edges
                    UNION ALL
                    SELECT e1.user_id, e2.peer_id
                    FROM directed_edges e1
                    JOIN directed_edges e2 ON e2.user_id = e1.peer_id
                    WHERE e2.peer_id <> e1.user_id
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = e1.user_id AND b.blocked_id = e2.peer_id)
                             OR (b.blocker_id = e2.peer_id AND b.blocked_id = e1.user_id)
                      )
                ) hop
                GROUP BY hop.user_id
            ),
            network AS (
                SELECT u.id AS user_id,
                       u.username,
                       u.full_name,
                       u.created_at,
                       COALESCE(d.direct_friends, 0) AS direct_friends,
                       COALESCE(e.extended_friends, 0) AS extended_friends
                FROM active_users u
                LEFT JOIN direct_counts d ON d.user_id = u.id
                LEFT JOIN extended_counts e ON e.user_id = u.id
            )
            """;

    private static final String ACTIVITY_CTE = """
            WITH opens AS (
                SELECT account_key, COUNT(*)::int AS app_opens
                FROM app_open_events
                WHERE opened_at >= ? AND opened_at < ?
                GROUP BY account_key
            ),
            sends AS (
                SELECT sender_key AS account_key,
                       COUNT(DISTINCT recipient_key) FILTER (WHERE recipient_key IS NOT NULL)::int AS people_chatted,
                       COUNT(DISTINCT group_id) FILTER (WHERE group_id IS NOT NULL)::int AS groups_chatted
                FROM message_send_events
                WHERE accepted_at >= ? AND accepted_at < ?
                GROUP BY sender_key
            ),
            active_keys AS (
                SELECT account_key FROM opens
                UNION
                SELECT account_key FROM sends
            ),
            activity AS (
                SELECT k.account_key,
                       a.user_id,
                       u.username,
                       u.full_name,
                       COALESCE(u.created_at, r.registered_at) AS created_at,
                       COALESCE(o.app_opens, 0) AS app_opens,
                       COALESCE(s.people_chatted, 0) AS people_chatted,
                       COALESCE(s.groups_chatted, 0) AS groups_chatted
                FROM active_keys k
                JOIN app_open_accounts a ON a.account_key = k.account_key
                LEFT JOIN users u ON u.id = a.user_id
                LEFT JOIN account_registration_events r ON r.account_key = k.account_key
                LEFT JOIN opens o ON o.account_key = k.account_key
                LEFT JOIN sends s ON s.account_key = k.account_key
            )
            """;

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
        return queryMonthlyCounts(
                year,
                """
                SELECT EXTRACT(MONTH FROM registered_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS month_num,
                       COUNT(*) AS total
                FROM account_registration_events
                WHERE registered_at >= ? AND registered_at < ?
                GROUP BY month_num
                """
        );
    }

    @Override
    public List<MonthlyCountPointDto> findMonthlyActiveUsers(int year) {
        return queryMonthlyCounts(
                year,
                """
                SELECT EXTRACT(MONTH FROM opened_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS month_num,
                       COUNT(DISTINCT account_key) AS total
                FROM app_open_events
                WHERE opened_at >= ? AND opened_at < ?
                GROUP BY month_num
                """
        );
    }

    @Override
    public List<MonthlyCountPointDto> findMonthlyFriendAcceptances(int year) {
        return queryMonthlyCounts(
                year,
                """
                SELECT EXTRACT(MONTH FROM created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS month_num,
                       COUNT(*) AS total
                FROM friendships
                WHERE created_at >= ? AND created_at < ?
                GROUP BY month_num
                """
        );
    }

    @Override
    public List<Integer> findAvailableRegistrationYears(int currentYear) {
        return queryAvailableYears(
                currentYear,
                "SELECT DISTINCT EXTRACT(YEAR FROM registered_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS y "
                        + "FROM account_registration_events ORDER BY y ASC"
        );
    }

    @Override
    public List<Integer> findAvailableActivityYears(int currentYear) {
        return queryAvailableYears(
                currentYear,
                "SELECT DISTINCT EXTRACT(YEAR FROM opened_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS y "
                        + "FROM app_open_events ORDER BY y ASC"
        );
    }

    @Override
    public List<Integer> findAvailableFriendshipYears(int currentYear) {
        return queryAvailableYears(
                currentYear,
                "SELECT DISTINCT EXTRACT(YEAR FROM created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int AS y "
                        + "FROM friendships ORDER BY y ASC"
        );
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
                        + " ORDER BY " + registrationOrderClause(sortBy, sortDir)
                        + " LIMIT ? OFFSET ?",
                JdbcAdminAnalyticsRepository::mapRegistrationRow,
                rowParams.toArray()
        );
        return OffsetPage.of(items, page, size, totalItems);
    }

    @Override
    public AdminFriendNetworkResponse findFriendNetwork(
            String name,
            ComparisonOperator directFriendsOp,
            Integer directFriendsValue,
            AdminUserSortField sortBy,
            SortDirection sortDir,
            int page,
            int size
    ) {
        Objects.requireNonNull(sortBy, "sortBy");
        Objects.requireNonNull(sortDir, "sortDir");

        long[] kpi = jdbcTemplate.queryForObject(
                FRIEND_NETWORK_CTE
                        + " SELECT COUNT(*) AS current_accounts,"
                        + " COUNT(*) FILTER (WHERE direct_friends > 0) AS connected_accounts"
                        + " FROM network",
                (rs, rowNum) -> new long[] {rs.getLong("current_accounts"), rs.getLong("connected_accounts")}
        );
        long currentAccounts = kpi == null ? 0L : kpi[0];
        long connectedAccounts = kpi == null ? 0L : kpi[1];

        List<String> predicates = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        String trimmedName = name == null ? null : name.strip();
        if (trimmedName != null && !trimmedName.isEmpty()) {
            predicates.add("lower(full_name) LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(trimmedName.toLowerCase(Locale.ROOT)) + "%");
        }
        if (directFriendsOp != null && directFriendsValue != null) {
            predicates.add("direct_friends " + sqlOperator(directFriendsOp) + " ?");
            params.add(directFriendsValue);
        }
        String whereClause = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);

        Long totalCount = jdbcTemplate.queryForObject(
                FRIEND_NETWORK_CTE + " SELECT COUNT(*) FROM network" + whereClause,
                Long.class,
                params.toArray()
        );
        long totalItems = totalCount == null ? 0L : totalCount;

        List<Object> rowParams = new ArrayList<>(params);
        rowParams.add(size);
        rowParams.add((long) page * size);

        List<AdminFriendNetworkRowDto> items = jdbcTemplate.query(
                FRIEND_NETWORK_CTE
                        + " SELECT user_id, username, full_name, created_at, direct_friends, extended_friends"
                        + " FROM network"
                        + whereClause
                        + " ORDER BY " + friendNetworkOrderClause(sortBy, sortDir)
                        + " LIMIT ? OFFSET ?",
                JdbcAdminAnalyticsRepository::mapFriendNetworkRow,
                rowParams.toArray()
        );
        return new AdminFriendNetworkResponse(
                currentAccounts,
                connectedAccounts,
                OffsetPage.of(items, page, size, totalItems)
        );
    }

    @Override
    public OffsetPage<AdminActivityRowDto> findActivity(
            LocalDate from,
            LocalDate to,
            String name,
            ActivityMetric metric,
            ComparisonOperator metricOp,
            Integer metricValue,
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

        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        params.add(start);
        params.add(end);

        List<String> predicates = new ArrayList<>();
        String trimmedName = name == null ? null : name.strip();
        if (trimmedName != null && !trimmedName.isEmpty()) {
            predicates.add("full_name IS NOT NULL AND lower(full_name) LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(trimmedName.toLowerCase(Locale.ROOT)) + "%");
        }
        if (metric != null && metricOp != null && metricValue != null) {
            predicates.add(metricColumn(metric) + " " + sqlOperator(metricOp) + " ?");
            params.add(metricValue);
        }
        String whereClause = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);

        Long totalCount = jdbcTemplate.queryForObject(
                ACTIVITY_CTE + " SELECT COUNT(*) FROM activity" + whereClause,
                Long.class,
                params.toArray()
        );
        long totalItems = totalCount == null ? 0L : totalCount;

        List<Object> rowParams = new ArrayList<>(params);
        rowParams.add(size);
        rowParams.add((long) page * size);

        List<AdminActivityRowDto> items = jdbcTemplate.query(
                ACTIVITY_CTE
                        + " SELECT account_key, user_id, username, full_name, created_at,"
                        + " app_opens, people_chatted, groups_chatted"
                        + " FROM activity"
                        + whereClause
                        + " ORDER BY " + activityOrderClause(sortBy, sortDir)
                        + " LIMIT ? OFFSET ?",
                JdbcAdminAnalyticsRepository::mapActivityRow,
                rowParams.toArray()
        );
        return OffsetPage.of(items, page, size, totalItems);
    }

    private long queryCount(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    private List<MonthlyCountPointDto> queryMonthlyCounts(int year, String sql) {
        Timestamp start = Timestamp.from(yearStart(year));
        Timestamp end = Timestamp.from(yearStart(year + 1));
        Map<Integer, Long> counts = new HashMap<>();
        jdbcTemplate.query(
                sql,
                rs -> {
                    counts.put(rs.getInt("month_num"), rs.getLong("total"));
                },
                start, end
        );
        return toTwelveMonths(year, counts);
    }

    private List<Integer> queryAvailableYears(int currentYear, String sql) {
        TreeSet<Integer> years = new TreeSet<>();
        years.add(currentYear);
        years.addAll(jdbcTemplate.queryForList(sql, Integer.class));
        return List.copyOf(years);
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

    private static String sqlOperator(ComparisonOperator op) {
        return switch (op) {
            case EQ -> "=";
            case LT -> "<";
            case GT -> ">";
        };
    }

    private static String metricColumn(ActivityMetric metric) {
        return switch (metric) {
            case APP_OPENS -> "app_opens";
            case PEOPLE_CHATTED -> "people_chatted";
            case GROUPS_CHATTED -> "groups_chatted";
        };
    }

    private static String registrationOrderClause(AdminUserSortField sortBy, SortDirection sortDir) {
        String direction = sortDir == SortDirection.DESC ? "DESC" : "ASC";
        return switch (sortBy) {
            case FULL_NAME -> "lower(COALESCE(u.full_name, '')) " + direction + ", r.account_key ASC";
            case CREATED_AT -> "r.registered_at " + direction + ", r.account_key ASC";
        };
    }

    private static String friendNetworkOrderClause(AdminUserSortField sortBy, SortDirection sortDir) {
        String direction = sortDir == SortDirection.DESC ? "DESC" : "ASC";
        return switch (sortBy) {
            case FULL_NAME -> "lower(full_name) " + direction + ", user_id ASC";
            case CREATED_AT -> "created_at " + direction + ", user_id ASC";
        };
    }

    private static String activityOrderClause(AdminUserSortField sortBy, SortDirection sortDir) {
        String direction = sortDir == SortDirection.DESC ? "DESC" : "ASC";
        return switch (sortBy) {
            case FULL_NAME -> "lower(COALESCE(full_name, '')) " + direction + ", account_key ASC";
            case CREATED_AT -> "created_at " + direction + " NULLS LAST, account_key ASC";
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

    private static AdminFriendNetworkRowDto mapFriendNetworkRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminFriendNetworkRowDto(
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getInt("direct_friends"),
                rs.getInt("extended_friends")
        );
    }

    private static AdminActivityRowDto mapActivityRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp createdTs = rs.getTimestamp("created_at");
        return new AdminActivityRowDto(
                rs.getObject("account_key", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                createdTs == null ? null : createdTs.toInstant(),
                rs.getInt("app_opens"),
                rs.getInt("people_chatted"),
                rs.getInt("groups_chatted")
        );
    }
}
