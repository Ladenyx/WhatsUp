package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.LoginRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Authenticates user/admin credentials against PostgreSQL and issues opaque session tokens. */
@Service
public class AuthLoginService {
    private static final int TOKEN_BYTES = 32;

    private final AuthAccountRepository accountRepository;
    private final SessionRepository sessionRepository;
    private final PasswordHasher passwordHasher;
    private final Clock clock;
    private final LoginChallengeService challenges;
    private final LoginAttemptLimiter limiter;
    private final SessionRevocationService revocations;
    private final SecureRandom random = new SecureRandom();

    public AuthLoginService(
            AuthAccountRepository accountRepository,
            SessionRepository sessionRepository,
            PasswordHasher passwordHasher,
            Clock clock, LoginChallengeService challenges, LoginAttemptLimiter limiter, SessionRevocationService revocations
    ) {
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository");
        this.sessionRepository = Objects.requireNonNull(sessionRepository, "sessionRepository");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.challenges = challenges;
        this.limiter = limiter;
        this.revocations = revocations;
    }

    @Transactional(noRollbackFor = AccountUnavailableException.class)
    public LoginResponse login(LoginRequest request) {
        if (request == null) { throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin đăng nhập bắt buộc."); }
        AuthInputValidation.field("username", request.username() == null || request.username().isBlank() ? "Vui lòng nhập tên đăng nhập." : "");
        AuthInputValidation.field("password", request.password() == null || request.password().isEmpty() ? "Vui lòng nhập mật khẩu." : "");
        AuthInputValidation.field("scope", request.scope() == null ? "Thiếu phạm vi đăng nhập." : "");
        if (request.scope() == SessionScope.USER_CLIENT && request.launchId() == null) {
            throw ApiException.validation("launchId", "VALIDATION_FAILED", "Thiếu mã lượt mở ứng dụng.");
        }
        boolean userClient = request.scope() == SessionScope.USER_CLIENT;
        if (userClient) { limiter.check(request.username()); }
        AuthAccountRecord account = accountRepository.findByUsernameIgnoreCase(request.username().strip())
                .orElseThrow(() -> {
                    if (userClient) { limiter.failed(request.username()); }
                    return new ApiException(ErrorCode.UNAUTHORIZED, "Tên đăng nhập hoặc mật khẩu không đúng.");
                });
        if (userClient) { limiter.check(request.username()); }
        if (account.status() != AccountStatus.ACTIVE) {
            var reason = account.status() == AccountStatus.LOCKED ? SessionRevocationReason.ACCOUNT_LOCKED : SessionRevocationReason.ACCOUNT_DELETED;
            revocations.revokeAllForUser(account.id(), reason, "Tài khoản không còn được phép sử dụng phiên.", null);
        }
        var temporary = challenges.findTemporary(account.id(), request.password());
        if (temporary.isEmpty() && (!passwordHasher.matches(request.password(), account.passwordHash())
                || challenges.isRetiredTemporary(account))) {
            if (userClient) {
                try { limiter.failed(request.username()); }
                catch (ApiException failure) {
                    if (account.status() != AccountStatus.ACTIVE) { throw new AccountUnavailableException(failure); }
                    throw failure;
                }
            }
            if (account.status() != AccountStatus.ACTIVE) {
                throw new AccountUnavailableException(ErrorCode.UNAUTHORIZED, "Tên đăng nhập hoặc mật khẩu không đúng.");
            }
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Tên đăng nhập hoặc mật khẩu không đúng.");
        }
        validateAccountEligible(account, request.scope());
        if (temporary.isPresent()) {
            var credential = temporary.orElseThrow();
            if (credential.completedAt() != null || credential.revokedAt() != null || !clock.instant().isBefore(credential.expiresAt())) {
                if (userClient) { limiter.failed(request.username()); }
                throw new ApiException(ErrorCode.RESOURCE_EXPIRED, "Mật khẩu tạm đã hết hạn hoặc không còn hiệu lực. Vui lòng yêu cầu khôi phục mật khẩu.");
            }
            if (!userClient) { throw new ApiException(ErrorCode.FORBIDDEN, "Đặt mật khẩu mới trong User Client trước khi mở Admin App."); }
            var response = challenges.passwordChangeRequired(account, credential);
            limiter.succeeded(request.username());
            return response;
        }
        if (userClient) { limiter.succeeded(request.username()); }
        if (!account.emailVerified()) {
            if (request.scope() == SessionScope.ADMIN_APP) {
                throw new ApiException(ErrorCode.EMAIL_NOT_VERIFIED, "Tài khoản chưa xác minh địa chỉ email.");
            }
            return challenges.emailRequired(account);
        }

        Instant now = clock.instant();
        if (request.scope() == SessionScope.ADMIN_APP) {
            // user_sessions_one_live_admin_uq permits at most one active ADMIN_APP session per account.
            sessionRepository.revokeActiveAdminSessions(account.id(), now, null);
        }

        String rawToken = generateOpaqueToken();
        String tokenHash = SessionTokenHasher.sha256Hex(rawToken);
        UUID sessionId = accountRepository.insertSession(account.id(), request.scope(), tokenHash, now);
        accountRepository.insertLoginLog(account.id(), request.scope(), now);
        if (request.scope() == SessionScope.USER_CLIENT && request.launchId() != null) {
            accountRepository.recordAppOpen(account.id(), request.launchId(), request.scope());
        }

        SessionInfo sessionInfo = new SessionInfo(
                sessionId,
                request.scope(),
                now,
                new AuthenticatedUserSummary(
                        account.id(),
                        account.username(),
                        account.fullName(),
                        account.email(),
                        account.role(),
                        account.status(),
                        account.emailVerified()
                )
        );
        return LoginResponse.sessionGranted(rawToken, sessionInfo);
    }

    private static void validateAccountEligible(AuthAccountRecord account, SessionScope scope) {
        if (account.status() == AccountStatus.LOCKED) {
            throw new AccountUnavailableException(ErrorCode.ACCOUNT_LOCKED, "Tài khoản của bạn hiện đang bị khóa.");
        }
        if (account.status() == AccountStatus.DELETED) {
            throw new AccountUnavailableException(ErrorCode.ACCOUNT_DELETED, "Tài khoản này đã bị xóa hoặc đang chờ hủy.");
        }
        if (scope == SessionScope.ADMIN_APP && account.role() != UserRole.ADMIN) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Tài khoản không có quyền quản trị viên.");
        }
    }

    /** Only this rejection must commit the account's session revocations. */
    static final class AccountUnavailableException extends ApiException {
        AccountUnavailableException(ErrorCode code, String message) { super(code, message); }
        AccountUnavailableException(ApiException source) {
            super(source.getErrorCode(), source.getMessage(), source.getDetails(), source.getRetryAfter());
        }
    }

    private String generateOpaqueToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
