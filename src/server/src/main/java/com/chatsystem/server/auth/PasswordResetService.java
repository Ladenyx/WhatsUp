package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.EmailSender;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Public recovery: an accepted request is never evidence that an account exists. */
@Service
public class PasswordResetService {
    private static final PasswordResetAcceptedResponse ACCEPTED = new PasswordResetAcceptedResponse(
            "ACCEPTED", "Nếu thông tin khớp, bạn sẽ nhận được email hướng dẫn.");
    private final AuthAccountRepository accounts;
    private final PasswordResetRepository resets;
    private final PasswordHasher hasher;
    private final EmailSender mail;
    private final PasswordResetLimiter requests;
    private final LoginAttemptLimiter attempts;
    private final LoginChallengeService challenges;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(AuthAccountRepository accounts, PasswordResetRepository resets, PasswordHasher hasher,
                                EmailSender mail, PasswordResetLimiter requests, LoginAttemptLimiter attempts,
                                LoginChallengeService challenges, PlatformTransactionManager tx, Clock clock) {
        this.accounts = accounts;
        this.resets = resets;
        this.hasher = hasher;
        this.mail = mail;
        this.requests = requests;
        this.attempts = attempts;
        this.challenges = challenges;
        this.transactions = new TransactionTemplate(tx);
        this.clock = clock;
    }

    public PasswordResetAcceptedResponse request(PasswordResetRequest request) {
        String username = AccountInputErrors.trim(request == null ? null : request.username());
        String email = AccountInputErrors.trim(request == null ? null : request.email());
        AuthInputValidation.field("username", AccountInputErrors.username(username));
        AuthInputValidation.field("email", AccountInputErrors.email(email));
        // Throttle before lookup: changing email, case, status or existence cannot bypass account limits.
        requests.acquire(username, email);
        return transactions.execute(status -> {
            var account = accounts.findByUsernameIgnoreCase(username).orElse(null);
            if (account == null || account.status() != AccountStatus.ACTIVE || !account.email().equalsIgnoreCase(email)) {
                return ACCEPTED;
            }
            String temporary = temporaryPassword();
            String hash = hasher.hash(temporary);
            var issued = clock.instant();
            var delivery = mail.sendPlainText(account.email(), "[WhatsUp] Khôi phục mật khẩu",
                    "Mật khẩu tạm: " + temporary + "\nChỉ dùng để đặt mật khẩu mới; hiệu lực 15 phút kể từ khi phát hành.");
            if (!delivery.sent()) { throw new ApiException(ErrorCode.EMAIL_DELIVERY_FAILED, "Không thể gửi email. Vui lòng thử lại."); }
            resets.issue(account.id(), hash, issued);
            return ACCEPTED;
        });
    }

    public LoginResponse verify(VerifyTemporaryPasswordRequest request) {
        String username = AccountInputErrors.trim(request == null ? null : request.username());
        AuthInputValidation.field("username", AccountInputErrors.username(username));
        AuthInputValidation.field("temporaryPassword", request == null || request.temporaryPassword() == null || request.temporaryPassword().isEmpty()
                ? "Nhập mật khẩu tạm" : "");
        attempts.check(username);
        return transactions.execute(status -> {
            var account = accounts.findByUsernameIgnoreCase(username).orElse(null);
            if (account == null || account.status() != AccountStatus.ACTIVE) { throw invalid(username); }
            attempts.check(username);
            var temporary = challenges.findTemporary(account.id(), request.temporaryPassword()).orElseThrow(() -> invalid(username));
            if (!clock.instant().isBefore(temporary.expiresAt())) {
                attempts.failed(username);
                throw new ApiException(ErrorCode.RESOURCE_EXPIRED, "Mật khẩu tạm đã hết hạn");
            }
            var response = challenges.passwordChangeRequired(account, temporary);
            attempts.succeeded(username);
            return response;
        });
    }

    private ApiException invalid(String username) {
        attempts.failed(username);
        return ApiException.validation("temporaryPassword", "INVALID_PASSWORD", "Mật khẩu tạm không hợp lệ");
    }

    private String temporaryPassword() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        return "Aa1!" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
