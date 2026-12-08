package com.chatsystem.server.profile;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.profile.ChangePasswordRequest;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.*;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ProfileSecurityService {
    private final ProfileSecurityRepository accounts;
    private final PasswordHasher hasher;
    private final SessionRepository sessions;
    private final SessionRevocationService revocations;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public ProfileSecurityService(ProfileSecurityRepository accounts, PasswordHasher hasher, SessionRepository sessions,
                                  SessionRevocationService revocations, PlatformTransactionManager tx, Clock clock) {
        this.accounts = accounts;
        this.hasher = hasher;
        this.sessions = sessions;
        this.revocations = revocations;
        this.transactions = new TransactionTemplate(tx);
        this.clock = clock;
    }

    public void changePassword(AuthenticatedSession session, ChangePasswordRequest request) {
        if (request == null) { throw ApiException.validation("currentPassword", "REQUIRED", "Nhập mật khẩu hiện tại."); }
        validateCurrentPassword(request.currentPassword());
        String error = AccountInputErrors.password(request.newPassword());
        if (!error.isEmpty()) { throw ApiException.validation("newPassword", "VALIDATION_FAILED", error); }
        transactions.executeWithoutResult(status -> {
            var account = requireAccount(session);
            checkPassword(request.currentPassword(), account.passwordHash());
            accounts.updatePassword(account.id(), hasher.hash(request.newPassword()), clock.instant());
            revocations.revokeAllForUser(account.id(), SessionRevocationReason.PASSWORD_CHANGED,
                    "Mật khẩu đã được thay đổi. Vui lòng đăng nhập lại.", session.sessionId());
        });
    }

    AuthAccountRecord requireAccount(AuthenticatedSession session) {
        if (session == null) { throw unauthorized(); }
        var account = accounts.lockedAccount(session.userId()).orElseThrow(ProfileSecurityService::unauthorized);
        var current = sessions.findBySessionId(session.sessionId()).orElseThrow(ProfileSecurityService::unauthorized);
        if (!current.userId().equals(account.id()) || current.revokedAt() != null) { throw unauthorized(); }
        if (current.scope() != SessionScope.USER_CLIENT) { throw new ApiException(ErrorCode.SESSION_SCOPE_MISMATCH, "Cần phiên User Client."); }
        if (account.status() != AccountStatus.ACTIVE) {
            throw new ApiException(account.status() == AccountStatus.LOCKED ? ErrorCode.ACCOUNT_LOCKED : ErrorCode.ACCOUNT_DELETED,
                    "Tài khoản không còn được phép thao tác.");
        }
        if (!account.emailVerified()) { throw new ApiException(ErrorCode.EMAIL_NOT_VERIFIED, "Tài khoản chưa xác minh email."); }
        return account;
    }

    void checkPassword(String password, String hash) {
        validateCurrentPassword(password);
        if (!hasher.matches(password, hash)) {
            throw ApiException.validation("currentPassword", "INVALID_PASSWORD", "Mật khẩu hiện tại không đúng.");
        }
    }

    private static void validateCurrentPassword(String password) {
        if (password == null || password.isBlank()) {
            throw ApiException.validation("currentPassword", "REQUIRED", "Nhập mật khẩu hiện tại.");
        }
    }

    private static ApiException unauthorized() { return new ApiException(ErrorCode.UNAUTHORIZED, "Phiên đăng nhập không còn hiệu lực."); }
}
