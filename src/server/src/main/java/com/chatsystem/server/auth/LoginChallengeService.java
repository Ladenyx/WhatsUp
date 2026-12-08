package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.dto.auth.ForcePasswordChangeRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.EmailSender;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Short-lived proof only: no operation in this service creates an application session. */
@Service
public class LoginChallengeService {
    private final LoginChallengeRepository repository;
    private final RegistrationRepository registrations;
    private final PasswordHasher hasher;
    private final EmailSender mail;
    private final PreSessionTokenStore tokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SessionRevocationService revocations;
    private final SecureRandom random = new SecureRandom();

    public LoginChallengeService(LoginChallengeRepository repository, RegistrationRepository registrations, PasswordHasher hasher,
                                 EmailSender mail, PreSessionTokenStore tokens, PlatformTransactionManager tx, Clock clock,
                                 SessionRevocationService revocations) {
        this.repository = repository;
        this.registrations = registrations;
        this.hasher = hasher;
        this.mail = mail;
        this.tokens = tokens;
        this.transactions = new TransactionTemplate(tx);
        this.clock = clock;
        this.revocations = revocations;
    }

    public Optional<LoginChallengeRepository.Temporary> findTemporary(UUID userId, String password) {
        // Only the newest issuance is considered; never PBKDF2 completed/revoked history. Expiry is checked for EF-5.
        return repository.temporaryCredentials(userId).stream()
                .filter(item -> item.completedAt() == null && item.revokedAt() == null)
                .filter(item -> hasher.matches(password, item.hash())).findFirst();
    }

    public boolean isRetiredTemporary(AuthAccountRecord account) {
        // Admin's legacy password_hash can still contain a revoked temporary hash after an email edit.
        return repository.accountPasswordWasTemporary(account.id(), account.passwordHash());
    }

    public LoginResponse passwordChangeRequired(AuthAccountRecord account, LoginChallengeRepository.Temporary temporary) {
        requireLiveTemporary(temporary);
        repository.markTemporaryAuthenticated(temporary.id(), clock.instant());
        String token = tokens.issue(PreSessionTokenStore.Purpose.FORCE_PASSWORD_CHANGE, temporary.id(), account.email(), temporary.expiresAt());
        return LoginResponse.forcePasswordChangeRequired(token, temporary.expiresAt());
    }

    public LoginResponse emailRequired(AuthAccountRecord account) {
        return transactions.execute(status -> {
            var current = repository.account(account.id()).orElseThrow(LoginChallengeService::invalidGrant);
            requireEmailAccount(current, account.email());
            Instant now = clock.instant();
            var previous = repository.emailCode(current.id(), current.email());
            Instant issued = previous.map(RegistrationRepository.Code::issuedAt).orElse(null);
            if (issued == null || !now.isBefore(issued.plusSeconds(60))) {
                checkEmailLimit(current.id(), null);
                issueEmail(current);
                issued = now;
            }
            // A fresh login grants ten minutes to verify/resend, not a new application session.
            Instant expires = now.plusSeconds(600);
            String token = tokens.issue(PreSessionTokenStore.Purpose.ACCOUNT_EMAIL, current.id(), current.email(), expires);
            return emailResponse(token, expires, current.email(), issued.plusSeconds(60));
        });
    }

    public LoginResponse resendEmail(String token) {
        var grant = tokens.require(token, PreSessionTokenStore.Purpose.ACCOUNT_EMAIL, null);
        return transactions.execute(status -> {
            var account = requireEmailGrant(grant);
            var previous = repository.emailCode(account.id(), account.email());
            checkEmailLimit(account.id(), previous.map(RegistrationRepository.Code::issuedAt).orElse(null));
            issueEmail(account);
            return emailResponse(token, grant.expiresAt(), account.email(), clock.instant().plusSeconds(60));
        });
    }

    public void verifyEmail(String token, VerifyEmailCodeRequest request) {
        AuthInputValidation.code(request.code());
        var grant = tokens.require(token, PreSessionTokenStore.Purpose.ACCOUNT_EMAIL, null);
        ApiException error = transactions.execute(status -> {
            var account = requireEmailGrant(grant);
            var code = repository.emailCode(account.id(), account.email()).orElseThrow(() -> expiredCode(false));
            Instant now = clock.instant();
            if (code.failedAttempts() >= 5 || code.consumedAt() != null || code.invalidatedAt() != null || !now.isBefore(code.expiresAt())) {
                throw expiredCode(code.failedAttempts() >= 5);
            }
            if (!hasher.matches(request.code(), code.verifier())) {
                registrations.failCode(code.id(), now);
                return new ApiException(ErrorCode.VALIDATION_ERROR, code.failedAttempts() >= 4 ? "Mã không còn hiệu lực" : "Mã xác thực không đúng");
            }
            repository.markEmailVerified(account.id(), code.id(), now);
            return null;
        });
        if (error != null) { throw error; }
        tokens.forget(token);
    }

    public void forcePasswordChange(String token, ForcePasswordChangeRequest request) {
        var grant = tokens.require(token, PreSessionTokenStore.Purpose.FORCE_PASSWORD_CHANGE, null);
        AuthInputValidation.field("newPassword", AccountInputErrors.password(request.newPassword()));
        transactions.executeWithoutResult(status -> {
            UUID userId = repository.temporaryUser(grant.subjectId()).orElseThrow(LoginChallengeService::invalidGrant);
            // Same lock order as login/Admin updates: user first, then its reset token.
            var account = repository.account(userId).orElseThrow(LoginChallengeService::invalidGrant);
            if (account.status() != AccountStatus.ACTIVE || !account.email().equalsIgnoreCase(grant.email())) { throw invalidGrant(); }
            tokens.require(token, PreSessionTokenStore.Purpose.FORCE_PASSWORD_CHANGE, grant.subjectId());
            var temporary = repository.liveTemporary(grant.subjectId(), userId).orElseThrow(LoginChallengeService::invalidGrant);
            requireLiveTemporary(temporary);
            String hash = hasher.hash(request.newPassword());
            requireLiveTemporary(temporary);
            repository.completePasswordChange(userId, temporary.id(), hash, clock.instant());
            revocations.revokeAllForUser(userId, SessionRevocationReason.PASSWORD_CHANGED,
                    "Mật khẩu đã được thay đổi. Vui lòng đăng nhập lại.", null);
        });
        tokens.forget(token);
    }

    private AuthAccountRecord requireEmailGrant(PreSessionTokenStore.Grant grant) {
        var account = repository.account(grant.subjectId()).orElseThrow(LoginChallengeService::invalidGrant);
        if (!clock.instant().isBefore(grant.expiresAt())) {
            throw new ApiException(ErrorCode.TRANSITION_TOKEN_EXPIRED, "Yêu cầu đã hết hạn");
        }
        requireEmailAccount(account, grant.email());
        return account;
    }

    private static void requireEmailAccount(AuthAccountRecord account, String email) {
        if (account.status() != AccountStatus.ACTIVE || account.emailVerified() || !account.email().equalsIgnoreCase(email)) {
            throw invalidGrant();
        }
    }

    private void requireLiveTemporary(LoginChallengeRepository.Temporary temporary) {
        if (temporary.completedAt() != null || temporary.revokedAt() != null || !clock.instant().isBefore(temporary.expiresAt())) {
            throw new ApiException(ErrorCode.RESOURCE_EXPIRED, "Mật khẩu tạm đã hết hạn hoặc không còn hiệu lực.");
        }
    }

    private void checkEmailLimit(UUID id, Instant lastIssued) {
        Instant now = clock.instant();
        if (lastIssued != null && now.isBefore(lastIssued.plusSeconds(60))) {
            throw ApiException.rateLimited("Chưa thể gửi mã. Vui lòng thử lại sau", Duration.between(now, lastIssued.plusSeconds(60)));
        }
        if (repository.issuedSince(id, now.minusSeconds(3600)) >= 5) {
            Instant next = repository.oldestEmailIssue(id, now.minusSeconds(3600)).orElse(now).plusSeconds(3600);
            throw ApiException.rateLimited("Chưa thể gửi mã. Vui lòng thử lại sau", Duration.between(now, next));
        }
    }

    private void issueEmail(AuthAccountRecord account) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        repository.issueEmailCode(account.id(), account.email(), hasher.hash(code), clock.instant());
        var delivery = mail.sendPlainText(account.email(), "[WhatsUp] Xác minh email tài khoản", "Mã xác minh: " + code + "\nHiệu lực tối đa 10 phút.");
        if (!delivery.sent()) { throw new ApiException(ErrorCode.EMAIL_DELIVERY_FAILED, delivery.errorMessage()); }
    }

    private static LoginResponse emailResponse(String token, Instant expires, String email, Instant resend) {
        return LoginResponse.emailVerificationRequired(token, expires, email.substring(0, 1) + "***" + email.substring(email.indexOf('@')), resend);
    }

    private static ApiException invalidGrant() { return new ApiException(ErrorCode.UNAUTHORIZED, "Quyền chuyển tiếp không còn hợp lệ."); }
    private static ApiException expiredCode(boolean exhausted) {
        return new ApiException(ErrorCode.RESOURCE_EXPIRED, exhausted ? "Mã không còn hiệu lực" : "Mã đã hết hạn hoặc không còn hiệu lực");
    }
}
