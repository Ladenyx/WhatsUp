package com.chatsystem.server.admin;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.PasswordHasher;
import com.chatsystem.server.auth.SessionRevocationService;
import com.chatsystem.server.mail.EmailDeliveryResult;
import com.chatsystem.server.mail.EmailSender;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Coordinates Admin App user lifecycle operations, queries, and login logs ({@code A-02}–{@code A-07}). */
@Service
public class AdminUserService {
    public static final int DEFAULT_LOGIN_LOG_LIMIT = 50;
    public static final int MAX_LOGIN_LOG_LIMIT = 100;
    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final Duration RESET_TOKEN_TTL = Duration.ofMinutes(15);
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{6,30}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@.\\s]+(\\.[^@.\\s]+)*$");
    private static final String TEMP_PASSWORD_UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String TEMP_PASSWORD_LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String TEMP_PASSWORD_DIGITS = "23456789";
    private static final String TEMP_PASSWORD_ALL =
            TEMP_PASSWORD_UPPER + TEMP_PASSWORD_LOWER + TEMP_PASSWORD_DIGITS + "@#$%";

    private final AdminUserRepository userRepository;
    private final AdminLoginLogRepository loginLogRepository;
    private final PasswordHasher passwordHasher;
    private final SessionRevocationService sessionRevocationService;
    private final EmailSender emailSender;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public AdminUserService(
            AdminUserRepository userRepository,
            AdminLoginLogRepository loginLogRepository,
            PasswordHasher passwordHasher,
            SessionRevocationService sessionRevocationService,
            EmailSender emailSender,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository");
        this.loginLogRepository = Objects.requireNonNull(loginLogRepository, "loginLogRepository");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher");
        this.sessionRevocationService = Objects.requireNonNull(sessionRevocationService, "sessionRevocationService");
        this.emailSender = Objects.requireNonNull(emailSender, "emailSender");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager"));
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public AdminUserDetailDto getUserDetail(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return requireUser(userId);
    }

    public AdminCreateUserResponse createUser(AdminCreateUserRequest request) {
        if (request == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu dữ liệu tạo tài khoản.");
        }
        String username = validateUsername(request.username());
        ValidatedProfile profile = validateProfile(
                request.fullName(), request.email(), request.address(), request.dateOfBirth());
        String initialPassword = generateTemporaryPassword();
        String passwordHash = passwordHasher.hash(initialPassword);
        UUID newUserId = UUID.randomUUID();
        Instant now = clock.instant();

        // Commit the created account before SMTP so email issues do not roll back or encourage duplicate creates.
        AdminUserDetailDto created = transactionTemplate.execute(status -> userRepository.insertUser(
                newUserId,
                username,
                profile.fullName(),
                profile.email(),
                profile.address(),
                profile.dateOfBirth(),
                request.gender(),
                passwordHash,
                now
        ));

        EmailDeliveryResult delivery = emailSender.sendPlainText(
                profile.email(),
                "[ChatSystem] Tài khoản mới đã được tạo",
                "Xin chào " + profile.fullName() + ",\n\n"
                        + "Quản trị viên đã tạo tài khoản cho bạn trên ChatSystem.\n"
                        + "Tên đăng nhập: " + username + "\n"
                        + "Mật khẩu ban đầu: " + initialPassword + "\n\n"
                        + "Vui lòng đăng nhập và đổi mật khẩu sớm để bảo mật tài khoản."
        );
        return new AdminCreateUserResponse(
                Objects.requireNonNull(created, "created"),
                delivery.sent(),
                delivery.sent() ? null : delivery.errorMessage()
        );
    }

    public AdminUserDetailDto updateUser(UUID userId, AdminUpdateUserRequest request) {
        Objects.requireNonNull(userId, "userId");
        if (request == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu dữ liệu cập nhật hồ sơ.");
        }
        ValidatedProfile profile = validateProfile(
                request.fullName(), request.email(), request.address(), request.dateOfBirth());

        return transactionTemplate.execute(status -> {
            AdminUserDetailDto existing = requireUser(userId);
            if (existing.status() == AccountStatus.DELETED) {
                throw new ApiException(ErrorCode.CONFLICT, "Không thể chỉnh sửa tài khoản đang ở trạng thái xóa mềm.");
            }
            return userRepository.updateUserProfile(
                    userId,
                    profile.fullName(),
                    profile.email(),
                    profile.address(),
                    profile.dateOfBirth(),
                    request.gender()
            );
        });
    }

    public AdminUserDetailDto lockUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return transactionTemplate.execute(status -> {
            AdminUserDetailDto existing = requireManageableNonAdmin(userId);
            if (existing.status() == AccountStatus.DELETED) {
                throw new ApiException(ErrorCode.CONFLICT, "Không thể khóa tài khoản đang ở trạng thái xóa mềm.");
            }
            AdminUserDetailDto updated = existing.status() == AccountStatus.LOCKED
                    ? existing
                    : userRepository.updateAccountStatus(userId, AccountStatus.LOCKED, null, null);
            sessionRevocationService.revokeAllForUser(
                    userId,
                    SessionRevocationReason.ACCOUNT_LOCKED,
                    "Tài khoản của bạn đã bị quản trị viên khóa.",
                    null
            );
            return updated;
        });
    }

    public AdminUserDetailDto unlockUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return transactionTemplate.execute(status -> {
            AdminUserDetailDto existing = requireManageableNonAdmin(userId);
            if (existing.status() == AccountStatus.DELETED) {
                throw new ApiException(ErrorCode.CONFLICT, "Không thể mở khóa tài khoản đang ở trạng thái xóa mềm.");
            }
            if (existing.status() == AccountStatus.ACTIVE) {
                return existing;
            }
            return userRepository.updateAccountStatus(userId, AccountStatus.ACTIVE, null, null);
        });
    }

    public AdminUserDetailDto softDeleteUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return transactionTemplate.execute(status -> {
            AdminUserDetailDto existing = requireManageableNonAdmin(userId);
            if (existing.status() == AccountStatus.DELETED) {
                throw new ApiException(ErrorCode.CONFLICT, "Tài khoản đã ở trạng thái xóa mềm.");
            }
            if (userRepository.isSoleAdminInAnyOpenGroupWithOtherMembers(userId)) {
                throw new ApiException(
                        ErrorCode.LAST_GROUP_ADMIN_REQUIRED,
                        "Người dùng đang là quản trị viên duy nhất của một nhóm còn thành viên khác."
                );
            }
            Instant now = clock.instant();
            Instant deletedAt = now.isBefore(existing.createdAt()) ? existing.createdAt() : now;
            AdminUserDetailDto updated = userRepository.updateAccountStatus(
                    userId,
                    AccountStatus.DELETED,
                    existing.status(),
                    deletedAt
            );
            sessionRevocationService.revokeAllForUser(
                    userId,
                    SessionRevocationReason.ACCOUNT_DELETED,
                    "Tài khoản của bạn đã bị quản trị viên xóa mềm.",
                    null
            );
            return updated;
        });
    }

    public AdminUserDetailDto restoreUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return transactionTemplate.execute(status -> {
            AdminUserDetailDto existing = requireManageableNonAdmin(userId);
            if (existing.status() != AccountStatus.DELETED) {
                throw new ApiException(ErrorCode.CONFLICT, "Tài khoản không ở trạng thái xóa mềm để khôi phục.");
            }
            if (clock.instant().isAfter(existing.restoreDeadlineAt())) {
                throw new ApiException(
                        ErrorCode.RESOURCE_EXPIRED,
                        "Thời hạn khôi phục 30 ngày của tài khoản đã hết."
                );
            }
            return userRepository.updateAccountStatus(
                    userId,
                    existing.statusBeforeDelete(),
                    null,
                    null
            );
        });
    }

    public void resetPassword(UUID userId, AdminResetPasswordRequest request) {
        Objects.requireNonNull(userId, "userId");
        if (request == null || request.expectedEmail() == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu email xác nhận đặt lại mật khẩu.");
        }
        AdminUserDetailDto existing = requireManageableNonAdmin(userId);
        if (existing.status() == AccountStatus.DELETED) {
            throw new ApiException(ErrorCode.CONFLICT, "Không thể đặt lại mật khẩu cho tài khoản đã xóa mềm.");
        }
        if (!existing.email().equalsIgnoreCase(request.expectedEmail().strip())) {
            throw new ApiException(
                    ErrorCode.CONFLICT,
                    "Email của tài khoản đã thay đổi. Vui lòng tải lại hồ sơ trước khi đặt lại mật khẩu."
            );
        }

        String temporaryPassword = generateTemporaryPassword();
        // Send the temporary password before mutating the database so SMTP failure keeps the old password intact.
        EmailDeliveryResult delivery = emailSender.sendPlainText(
                existing.email(),
                "[ChatSystem] Mật khẩu tạm thời mới",
                "Xin chào " + existing.fullName() + ",\n\n"
                        + "Quản trị viên đã đặt lại mật khẩu cho tài khoản @" + existing.username() + ".\n"
                        + "Mật khẩu tạm thời: " + temporaryPassword + "\n"
                        + "Hiệu lực sử dụng: 15 phút kể từ khi cấp."
        );
        if (!delivery.sent()) {
            throw new ApiException(ErrorCode.EMAIL_DELIVERY_FAILED, delivery.errorMessage());
        }

        String passwordHash = passwordHasher.hash(temporaryPassword);
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(RESET_TOKEN_TTL);
        transactionTemplate.executeWithoutResult(status -> {
            userRepository.applyAdminPasswordReset(userId, passwordHash, issuedAt, expiresAt);
            sessionRevocationService.revokeAllForUser(
                    userId,
                    SessionRevocationReason.PASSWORD_CHANGED,
                    "Mật khẩu tài khoản của bạn đã được quản trị viên đặt lại.",
                    null
            );
        });
    }

    public CursorPage<AdminLoginHistoryItemDto> getUserLoginHistory(UUID userId, int limit, String rawCursor) {
        Objects.requireNonNull(userId, "userId");
        if (!userRepository.existsById(userId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng.");
        }
        int validatedLimit = validateLogLimit(limit);
        LoginLogCursor cursor = LoginLogCursor.decode(rawCursor);
        return loginLogRepository.findByUserId(userId, validatedLimit, cursor);
    }

    public CursorPage<AdminLoginHistoryItemDto> listGlobalLoginLogs(int limit, String rawCursor) {
        int validatedLimit = validateLogLimit(limit);
        LoginLogCursor cursor = LoginLogCursor.decode(rawCursor);
        return loginLogRepository.findAll(validatedLimit, cursor);
    }

    public OffsetPage<AdminUserFriendDto> getUserFriends(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        if (!userRepository.existsById(userId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng.");
        }
        if (page < 0) {
            throw ApiException.validation("page", "INVALID_PAGE", "Chỉ số trang (page) phải >= 0.");
        }
        if (size < 1 || size > ApiHeaders.MAX_PAGE_SIZE) {
            throw ApiException.validation(
                    "size",
                    "INVALID_SIZE",
                    "Kích thước trang (size) phải từ 1 đến " + ApiHeaders.MAX_PAGE_SIZE + "."
            );
        }
        return userRepository.findDirectFriends(userId, page, size);
    }

    private AdminUserDetailDto requireUser(UUID userId) {
        return userRepository.findUserDetailById(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản người dùng."));
    }

    private AdminUserDetailDto requireManageableNonAdmin(UUID userId) {
        AdminUserDetailDto user = requireUser(userId);
        if (user.role() == UserRole.ADMIN) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Không thể thực hiện thao tác này trên tài khoản quản trị.");
        }
        return user;
    }

    private static int validateLogLimit(int limit) {
        if (limit < 1 || limit > MAX_LOGIN_LOG_LIMIT) {
            throw ApiException.validation(
                    "limit",
                    "INVALID_LIMIT",
                    "Giới hạn bản ghi (limit) phải từ 1 đến " + MAX_LOGIN_LOG_LIMIT + "."
            );
        }
        return limit;
    }

    private static String validateUsername(String raw) {
        String username = raw == null ? "" : raw.strip();
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw ApiException.validation(
                    "username",
                    "INVALID_USERNAME",
                    "Tên đăng nhập phải dài 6-30 ký tự, chỉ gồm chữ không dấu, số, _ hoặc -."
            );
        }
        return username;
    }

    private ValidatedProfile validateProfile(
            String rawFullName,
            String rawEmail,
            String rawAddress,
            LocalDate dateOfBirth
    ) {
        String fullName = rawFullName == null ? "" : rawFullName.strip();
        if (fullName.isEmpty() || fullName.length() > 100) {
            throw ApiException.validation("fullName", "INVALID_FULL_NAME", "Họ tên phải dài 1-100 ký tự.");
        }
        String email = rawEmail == null ? "" : rawEmail.strip();
        if (email.isEmpty() || email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            throw ApiException.validation("email", "INVALID_EMAIL", "Địa chỉ email không hợp lệ.");
        }
        String address = rawAddress == null ? null : rawAddress.strip();
        if (address != null && address.isEmpty()) {
            address = null;
        } else if (address != null && address.length() > 255) {
            throw ApiException.validation("address", "INVALID_ADDRESS", "Địa chỉ không được vượt quá 255 ký tự.");
        }
        if (dateOfBirth != null && dateOfBirth.isAfter(LocalDate.now(clock.withZone(VIETNAM_ZONE)))) {
            throw ApiException.validation("dateOfBirth", "INVALID_DOB", "Ngày sinh không được ở tương lai.");
        }
        return new ValidatedProfile(fullName, email, address, dateOfBirth);
    }

    private String generateTemporaryPassword() {
        char[] chars = new char[12];
        chars[0] = pick(TEMP_PASSWORD_UPPER);
        chars[1] = pick(TEMP_PASSWORD_LOWER);
        chars[2] = pick(TEMP_PASSWORD_DIGITS);
        for (int i = 3; i < chars.length; i++) {
            chars[i] = pick(TEMP_PASSWORD_ALL);
        }
        for (int i = chars.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }

    private char pick(String alphabet) {
        return alphabet.charAt(random.nextInt(alphabet.length()));
    }

    private record ValidatedProfile(String fullName, String email, String address, LocalDate dateOfBirth) {
    }
}
