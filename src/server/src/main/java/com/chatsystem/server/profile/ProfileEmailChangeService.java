package com.chatsystem.server.profile;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.profile.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.*;
import com.chatsystem.server.mail.EmailSender;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ProfileEmailChangeService {
    private final ProfileEmailChangeRepository repository;
    private final ProfileSecurityService security;
    private final PasswordHasher hasher;
    private final EmailSender mail;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public ProfileEmailChangeService(ProfileEmailChangeRepository repository, ProfileSecurityService security,
                                    PasswordHasher hasher, EmailSender mail, PlatformTransactionManager tx, Clock clock) {
        this.repository = repository;
        this.security = security;
        this.hasher = hasher;
        this.mail = mail;
        this.transactions = new TransactionTemplate(tx);
        this.clock = clock;
    }

    public EmailChangeChallengeResponse request(AuthenticatedSession session, ChangeEmailRequest request) {
        String email = AccountInputErrors.trim(request == null ? null : request.newEmail()).toLowerCase(Locale.ROOT);
        String error = AccountInputErrors.email(email);
        if (!error.isEmpty()) { throw ApiException.validation("newEmail", "INVALID_EMAIL", error); }
        return transactions.execute(status -> {
            var account = security.requireAccount(session);
            security.checkPassword(request.currentPassword(), account.passwordHash());
            if (email.equalsIgnoreCase(account.email())) {
                throw ApiException.validation("newEmail", "UNCHANGED_EMAIL", "Dùng email khác với email hiện tại");
            }
            requireAvailable(email, account.id());
            checkLimit(account.id());
            return issue(account.id(), email);
        });
    }

    public EmailChangeChallengeResponse resend(AuthenticatedSession session) {
        return transactions.execute(status -> {
            var account = security.requireAccount(session);
            var code = requirePending(account.id());
            requireAvailable(code.targetEmail(), account.id());
            checkLimit(account.id());
            return issue(account.id(), code.targetEmail());
        });
    }

    public ProfileData verify(AuthenticatedSession session, VerifyEmailCodeRequest request) {
        if (request == null || request.code() == null || !request.code().matches("[0-9]{6}")) {
            throw ApiException.validation("code", "INVALID_CODE", "Nhập đủ 6 chữ số");
        }
        // Returning an error commits failed_attempts instead of rolling it back with the exception.
        record Result(ProfileData profile, ApiException failure) {}
        Result result;
        try {
            result = transactions.execute(status -> {
                var account = security.requireAccount(session);
                var code = requirePending(account.id());
                if (!hasher.matches(request.code(), code.hash())) {
                    repository.fail(code, clock.instant());
                    return new Result(null, ApiException.validation("code", "INVALID_CODE",
                            code.failedAttempts() >= 4 ? "Mã không còn hiệu lực" : "Mã xác thực không đúng"));
                }
                requireAvailable(code.targetEmail(), account.id());
                if (!clock.instant().isBefore(code.expiresAt())) { throw expired(); }
                return new Result(repository.complete(account.id(), code, clock.instant()), null);
            });
        } catch (DuplicateKeyException conflict) { throw unavailable(); }
        if (result.failure() != null) { throw result.failure(); }
        return result.profile();
    }

    public void cancel(AuthenticatedSession session) {
        transactions.executeWithoutResult(status -> {
            var account = security.requireAccount(session);
            repository.cancel(account.id(), clock.instant());
        });
    }

    private ProfileEmailChangeRepository.Code requirePending(UUID userId) {
        var code = repository.latest(userId).orElseThrow(ProfileEmailChangeService::expired);
        if (code.consumedAt() != null || code.invalidatedAt() != null
                || !clock.instant().isBefore(code.expiresAt())) { throw expired(); }
        return code;
    }

    private void checkLimit(UUID userId) {
        Instant now = clock.instant();
        var issues = repository.issuesSince(userId, now.minusSeconds(3600));
        Instant next = issues.size() >= 5 ? issues.getFirst().plusSeconds(3600)
                : issues.isEmpty() ? now : issues.getLast().plusSeconds(60);
        if (now.isBefore(next)) {
            throw ApiException.rateLimited("Chưa thể gửi mã. Vui lòng thử lại sau", Duration.between(now, next));
        }
    }

    private EmailChangeChallengeResponse issue(UUID userId, String email) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        Instant now = clock.instant();
        repository.issue(userId, email, hasher.hash(code), now);
        var delivery = mail.sendPlainText(email, "[WhatsUp] Xác minh email mới", "Mã xác minh: " + code + "\nHiệu lực tối đa 10 phút.");
        if (!delivery.sent()) { throw new ApiException(ErrorCode.EMAIL_DELIVERY_FAILED, "Không thể gửi email. Vui lòng thử lại."); }
        return new EmailChangeChallengeResponse(email.substring(0, 1) + "***" + email.substring(email.indexOf('@')), now.plusSeconds(600), now.plusSeconds(60));
    }

    private void requireAvailable(String email, UUID userId) {
        if (repository.emailExists(email, userId)) { throw unavailable(); }
    }
    private static ApiException unavailable() { return new ApiException(ErrorCode.EMAIL_ALREADY_EXISTS, "Không thể sử dụng email này"); }
    private static ApiException expired() { return new ApiException(ErrorCode.RESOURCE_EXPIRED, "Mã đã hết hạn hoặc không còn hiệu lực"); }
}
