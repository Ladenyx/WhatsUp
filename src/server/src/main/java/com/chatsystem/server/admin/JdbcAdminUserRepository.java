package com.chatsystem.server.admin;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.AdminUserListItemDto;
import com.chatsystem.server.api.ApiException;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAdminUserRepository implements AdminUserRepository {
    private static final Duration SOFT_DELETE_RETENTION = Duration.ofDays(30);

    private static final String DIRECT_FRIEND_FILTER = """
            FROM friendships f
            JOIN users peer ON peer.id = CASE
                WHEN f.user_low_id = ? THEN f.user_high_id
                ELSE f.user_low_id
            END
            WHERE (f.user_low_id = ? OR f.user_high_id = ?)
              AND peer.status <> 'DELETED'
              AND NOT EXISTS (
                  SELECT 1 FROM blocks b
                  WHERE (b.blocker_id = ? AND b.blocked_id = peer.id)
                     OR (b.blocker_id = peer.id AND b.blocked_id = ?)
              )
            """;

    private static final String USER_DETAIL_SELECT = """
            SELECT u.id,
                   u.username,
                   u.full_name,
                   u.email,
                   u.address,
                   u.date_of_birth,
                   u.gender,
                   u.role,
                   u.status,
                   u.status_before_delete,
                   u.email_verified_at,
                   u.created_at,
                   u.deleted_at,
                   (
                       SELECT COUNT(*)
                       FROM friendships f
                       JOIN users peer ON peer.id = CASE
                           WHEN f.user_low_id = u.id THEN f.user_high_id
                           ELSE f.user_low_id
                       END
                       WHERE (f.user_low_id = u.id OR f.user_high_id = u.id)
                         AND peer.status <> 'DELETED'
                         AND NOT EXISTS (
                             SELECT 1 FROM blocks b
                             WHERE (b.blocker_id = u.id AND b.blocked_id = peer.id)
                                OR (b.blocker_id = peer.id AND b.blocked_id = u.id)
                         )
                   ) AS direct_friend_count
            FROM users u
            WHERE u.id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcAdminUserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public OffsetPage<AdminUserListItemDto> findUsers(AdminUserQuery query) {
        Objects.requireNonNull(query, "query");
        List<String> predicates = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (query.name() != null) {
            predicates.add("lower(full_name) LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(query.name().toLowerCase(Locale.ROOT)) + "%");
        }
        if (query.username() != null) {
            predicates.add("lower(username) LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(query.username().toLowerCase(Locale.ROOT)) + "%");
        }
        if (query.status() != null) {
            predicates.add("status = ?");
            params.add(query.status().name());
        }

        String whereClause = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
        Long totalCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users" + whereClause,
                Long.class,
                params.toArray()
        );
        long totalItems = totalCount == null ? 0L : totalCount;

        List<Object> rowParams = new ArrayList<>(params);
        rowParams.add(query.size());
        rowParams.add((long) query.page() * query.size());

        List<AdminUserListItemDto> items = jdbcTemplate.query(
                "SELECT id, username, full_name, role, status, created_at FROM users"
                        + whereClause
                        + " ORDER BY " + orderClause(query.sortBy(), query.sortDir())
                        + " LIMIT ? OFFSET ?",
                JdbcAdminUserRepository::mapUserRow,
                rowParams.toArray()
        );
        return OffsetPage.of(items, query.page(), query.size(), totalItems);
    }

    @Override
    public Optional<AdminUserDetailDto> findUserDetailById(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return jdbcTemplate.query(USER_DETAIL_SELECT, JdbcAdminUserRepository::mapDetailRow, userId)
                .stream()
                .findFirst();
    }

    @Override
    public boolean existsById(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM users WHERE id = ?)",
                Boolean.class,
                userId
        );
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public AdminUserDetailDto insertUser(
            UUID userId,
            String username,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            Gender gender,
            String passwordHash,
            Instant now
    ) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(fullName, "fullName");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(passwordHash, "passwordHash");
        Objects.requireNonNull(now, "now");

        Timestamp createdTs = Timestamp.from(now);
        Date dobDate = dateOfBirth == null ? null : Date.valueOf(dateOfBirth);
        String genderDb = gender == null ? null : gender.databaseValue();
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO users (
                        id, username, email, full_name, address, date_of_birth, gender,
                        role, status, status_before_delete, password_hash, email_verified_at, created_at, deleted_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 'USER', 'ACTIVE', NULL, ?, ?, ?, NULL)
                    """,
                    userId, username, email, fullName, address, dobDate, genderDb,
                    passwordHash, createdTs, createdTs
            );
        } catch (DataIntegrityViolationException ex) {
            throw translateConstraintViolation(ex);
        }
        return findUserDetailById(userId).orElseThrow();
    }

    @Override
    public AdminUserDetailDto updateUserProfile(
            UUID userId,
            String fullName,
            String email,
            String address,
            LocalDate dateOfBirth,
            Gender gender
    ) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(fullName, "fullName");
        Objects.requireNonNull(email, "email");

        Date dobDate = dateOfBirth == null ? null : Date.valueOf(dateOfBirth);
        String genderDb = gender == null ? null : gender.databaseValue();
        try {
            int updated = jdbcTemplate.update(
                    """
                    UPDATE users
                    SET full_name = ?, email = ?, address = ?, date_of_birth = ?, gender = ?
                    WHERE id = ?
                    """,
                    fullName, email, address, dobDate, genderDb, userId
            );
            if (updated == 0) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng.");
            }
        } catch (DataIntegrityViolationException ex) {
            throw translateConstraintViolation(ex);
        }
        return findUserDetailById(userId).orElseThrow();
    }

    @Override
    public AdminUserDetailDto updateAccountStatus(
            UUID userId,
            AccountStatus newStatus,
            AccountStatus statusBeforeDelete,
            Instant deletedAt
    ) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(newStatus, "newStatus");
        String beforeDeleteDb = statusBeforeDelete == null ? null : statusBeforeDelete.name();
        Timestamp deletedTs = deletedAt == null ? null : Timestamp.from(deletedAt);

        int updated = jdbcTemplate.update(
                "UPDATE users SET status = ?, status_before_delete = ?, deleted_at = ? WHERE id = ?",
                newStatus.name(), beforeDeleteDb, deletedTs, userId
        );
        if (updated == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng.");
        }
        return findUserDetailById(userId).orElseThrow();
    }

    @Override
    public boolean isSoleAdminInAnyOpenGroupWithOtherMembers(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        Boolean result = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM conversations c
                    JOIN conversation_members cm ON cm.conversation_id = c.id
                    WHERE c.type = 'GROUP'
                      AND c.closed_at IS NULL
                      AND cm.user_id = ?
                      AND cm.role = 'ADMIN'
                      AND cm.left_at IS NULL
                      AND EXISTS (
                          SELECT 1 FROM conversation_members other_member
                          WHERE other_member.conversation_id = c.id
                            AND other_member.user_id <> ?
                            AND other_member.left_at IS NULL
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM conversation_members other_admin
                          WHERE other_admin.conversation_id = c.id
                            AND other_admin.user_id <> ?
                            AND other_admin.role = 'ADMIN'
                            AND other_admin.left_at IS NULL
                      )
                )
                """,
                Boolean.class,
                userId, userId, userId
        );
        return Boolean.TRUE.equals(result);
    }

    @Override
    public void applyAdminPasswordReset(UUID userId, String newPasswordHash, Instant issuedAt, Instant expiresAt) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(newPasswordHash, "newPasswordHash");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");

        int updated = jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE id = ?",
                newPasswordHash, userId
        );
        if (updated == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng.");
        }
        Timestamp issuedTs = Timestamp.from(issuedAt);
        jdbcTemplate.update(
                """
                UPDATE password_reset_tokens
                SET revoked_at = GREATEST(?, issued_at, COALESCE(authenticated_at, issued_at))
                WHERE user_id = ?
                  AND completed_at IS NULL
                  AND revoked_at IS NULL
                """,
                issuedTs, userId
        );
        jdbcTemplate.update(
                """
                INSERT INTO password_reset_tokens (
                    user_id, purpose, temporary_password_hash, issued_at, expires_at
                ) VALUES (?, 'ADMIN_RESET', ?, ?, ?)
                """,
                userId, newPasswordHash, issuedTs, Timestamp.from(expiresAt)
        );
    }

    @Override
    public OffsetPage<AdminUserFriendDto> findDirectFriends(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        Long totalCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) " + DIRECT_FRIEND_FILTER,
                Long.class,
                userId, userId, userId, userId, userId
        );
        long totalItems = totalCount == null ? 0L : totalCount;

        List<AdminUserFriendDto> items = jdbcTemplate.query(
                """
                SELECT peer.id AS user_id,
                       peer.username,
                       peer.full_name,
                       peer.status,
                       f.created_at AS friends_since
                """
                        + DIRECT_FRIEND_FILTER
                        + " ORDER BY lower(peer.full_name) ASC, peer.id ASC LIMIT ? OFFSET ?",
                JdbcAdminUserRepository::mapFriendRow,
                userId, userId, userId, userId, userId, size, (long) page * size
        );
        return OffsetPage.of(items, page, size, totalItems);
    }

    private static RuntimeException translateConstraintViolation(DataIntegrityViolationException ex) {
        String message = ex.getMostSpecificCause() != null
                ? ex.getMostSpecificCause().getMessage()
                : ex.getMessage();
        String normalized = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (normalized.contains("users_username_uq")) {
            return new ApiException(ErrorCode.USERNAME_ALREADY_EXISTS, "Tên đăng nhập đã tồn tại trong hệ thống.");
        }
        if (normalized.contains("users_email_uq")) {
            return new ApiException(ErrorCode.EMAIL_ALREADY_EXISTS, "Địa chỉ email đã được sử dụng.");
        }
        return ex;
    }

    private static String orderClause(AdminUserSortField sortBy, SortDirection sortDir) {
        String direction = sortDir == SortDirection.DESC ? "DESC" : "ASC";
        return switch (sortBy) {
            case FULL_NAME -> "lower(full_name) " + direction + ", id ASC";
            case CREATED_AT -> "created_at " + direction + ", id ASC";
        };
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static AdminUserListItemDto mapUserRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminUserListItemDto(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                UserRole.valueOf(rs.getString("role")),
                AccountStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private static AdminUserDetailDto mapDetailRow(ResultSet rs, int rowNum) throws SQLException {
        Date dobDate = rs.getDate("date_of_birth");
        String genderRaw = rs.getString("gender");
        String beforeDeleteRaw = rs.getString("status_before_delete");
        Timestamp deletedTs = rs.getTimestamp("deleted_at");
        Instant deletedAt = deletedTs == null ? null : deletedTs.toInstant();
        Instant restoreDeadlineAt = deletedAt == null ? null : deletedAt.plus(SOFT_DELETE_RETENTION);

        return new AdminUserDetailDto(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getString("address"),
                dobDate == null ? null : dobDate.toLocalDate(),
                genderRaw == null ? null : Gender.fromDatabaseValue(genderRaw),
                UserRole.valueOf(rs.getString("role")),
                AccountStatus.valueOf(rs.getString("status")),
                beforeDeleteRaw == null ? null : AccountStatus.valueOf(beforeDeleteRaw),
                rs.getTimestamp("email_verified_at") != null,
                rs.getTimestamp("created_at").toInstant(),
                deletedAt,
                restoreDeadlineAt,
                rs.getInt("direct_friend_count")
        );
    }

    private static AdminUserFriendDto mapFriendRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminUserFriendDto(
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                AccountStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("friends_since").toInstant()
        );
    }
}
