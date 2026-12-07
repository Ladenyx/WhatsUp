package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.FieldError;
import com.chatsystem.common.domain.AccountInputErrors;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.ChangeRegistrationEmailRequest;
import com.chatsystem.common.dto.auth.CompleteRegistrationRequest;
import com.chatsystem.common.dto.auth.CreateRegistrationRequest;
import com.chatsystem.common.dto.auth.RegistrationChallengeResponse;
import com.chatsystem.common.dto.auth.UsernameAvailabilityResponse;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.auth.VerifyRegistrationResponse;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.EmailSender;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** U-01: pending credentials -> email OTP -> profile completion, never an application-session grant. */
@Service
public class AuthRegistrationService {
    private final RegistrationRepository repository;
    private final PasswordHasher hasher;
    private final EmailSender mail;
    private final TransactionTemplate transactions;
    private final PreSessionTokenStore tokens;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public AuthRegistrationService(RegistrationRepository repository, PasswordHasher hasher, EmailSender mail,
                                   PlatformTransactionManager transactionManager, PreSessionTokenStore tokens, Clock clock) {
        this.repository = repository;
        this.hasher = hasher;
        this.mail = mail;
        this.transactions = new TransactionTemplate(transactionManager);
        this.tokens = tokens;
        this.clock = clock;
    }

    public RegistrationChallengeResponse create(CreateRegistrationRequest request) {
        AuthInputValidation.field("username", AccountInputErrors.username(request.username()));
        AuthInputValidation.field("email", AccountInputErrors.email(request.email()));
        AuthInputValidation.field("password", AccountInputErrors.password(request.password()));
        String username = request.username().strip();
        String email = request.email().strip();
        return transactions.execute(status -> {
            repository.lockEmail(email);
            checkUnique(username, email);
            checkSendLimit(email, 60);
            Instant now = clock.instant();
            UUID id = UUID.randomUUID();
            repository.insertPending(id, username, email, hasher.hash(request.password()), now, now.plusSeconds(1800));
            sendCode(id, email, now);
            return challenge(id, email, now.plusSeconds(1800), now);
        });
    }

    public VerifyRegistrationResponse verify(UUID id, VerifyEmailCodeRequest request) {
        AuthInputValidation.code(request.code());
        // A rejected OTP must commit its failed-attempt counter, not roll it back with the API error.
        Verification result = transactions.execute(status -> {
            var pending = requireLive(id);
            if (pending.verifiedAt() != null) {
                throw new ApiException(ErrorCode.CONFLICT, "Email đã được xác minh. Tiếp tục hoàn tất hồ sơ.");
            }
            var code = repository.latestCode(id).orElseThrow(() -> expired("Mã xác minh không còn hiệu lực."));
            Instant now = clock.instant();
            if (!now.isBefore(code.expiresAt()) || code.failedAttempts() >= 5
                    || code.consumedAt() != null || code.invalidatedAt() != null) {
                throw expired(code.failedAttempts() >= 5 ? "Mã không còn hiệu lực" : "Mã đã hết hạn hoặc không còn hiệu lực");
            }
            if (!hasher.matches(request.code(), code.verifier())) {
                repository.failCode(code.id(), now);
                return new Verification(null, new ApiException(ErrorCode.VALIDATION_ERROR, code.failedAttempts() >= 4 ? "Mã không còn hiệu lực" : "Mã xác thực không đúng"));
            }
            repository.markVerified(id, code.id(), now);
            String token = tokens.issue(PreSessionTokenStore.Purpose.REGISTRATION_COMPLETE, id, pending.email(), pending.expiresAt());
            return new Verification(new VerifyRegistrationResponse(id, token, pending.expiresAt()), null);
        });
        if (result.error() != null) { throw result.error(); }
        return result.response();
    }

    public RegistrationChallengeResponse resend(UUID id) {
        return transactions.execute(status -> {
            var pending = requireLive(id);
            if (pending.verifiedAt() != null) {
                throw new ApiException(ErrorCode.CONFLICT, "Email đã được xác minh.");
            }
            checkRegistrationLimit(id, 60);
            checkSendLimit(pending.email(), 60);
            Instant now = clock.instant();
            sendCode(id, pending.email(), now);
            return challenge(id, pending.email(), pending.expiresAt(), now);
        });
    }

    public AuthenticatedUserSummary complete(UUID id, CompleteRegistrationRequest request) {
        AuthInputValidation.field("completionToken", request.completionToken() == null || request.completionToken().isBlank()
                ? "Cần xác minh email trước khi hoàn tất đăng ký." : "");
        var grant = tokens.require(request.completionToken(), PreSessionTokenStore.Purpose.REGISTRATION_COMPLETE, id);
        AuthenticatedUserSummary user = transactions.execute(status -> {
            var pending = requireLive(id);
            if (pending.verifiedAt() == null || !pending.email().equalsIgnoreCase(grant.email())) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "Cần xác minh email trước khi hoàn tất đăng ký.");
            }
            var profile = RegistrationProfile.from(pending.username(), pending.email(), request,
                    LocalDate.now(clock.withZone(ZoneId.of("Asia/Ho_Chi_Minh"))));
            checkUnique(pending.username(), pending.email());
            var created = repository.insertVerifiedUser(pending, profile, clock.instant()).orElseThrow(() -> {
                // ON CONFLICT may have waited for another transaction: re-read its committed user.
                checkUnique(pending.username(), pending.email());
                return new ApiException(ErrorCode.CONFLICT, "Thông tin đăng ký không còn sử dụng được.");
            });
            repository.markCompletedAndCancelOtherAttempts(id, pending.email(), clock.instant());
            return created;
        });
        tokens.forget(request.completionToken());
        return user;
    }

    public void cancel(UUID id) {
        transactions.executeWithoutResult(status -> {
            var pending = lockPending(id);
            if (pending.completedAt() == null) {
                repository.cancel(id, clock.instant());
            }
        });
    }

    private RegistrationRepository.Pending lockPending(UUID id) {
        return lockPending(id, null);
    }

    private RegistrationRepository.Pending lockPending(UUID id, String targetEmail) {
        repository.lockRegistration(id);
        var pending = repository.find(id, false).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu đăng ký."));
        java.util.stream.Stream.of(pending.email(), targetEmail == null ? pending.email() : targetEmail)
                .map(email -> email.toLowerCase(Locale.ROOT)).distinct().sorted().forEach(repository::lockEmail);
        return repository.find(id, true).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu đăng ký."));
    }

    private RegistrationRepository.Pending requireLive(UUID id) {
        var pending = lockPending(id);
        if (pending.cancelledAt() != null || pending.completedAt() != null || !clock.instant().isBefore(pending.expiresAt())) {
            throw expired("Yêu cầu đã hết hạn");
        }
        return pending;
    }

    public UsernameAvailabilityResponse usernameAvailability(String username) {
        AuthInputValidation.field("username", AccountInputErrors.username(username));
        return new UsernameAvailabilityResponse(!repository.usernameExists(username.strip()));
    }

    public RegistrationChallengeResponse changeEmail(UUID id, ChangeRegistrationEmailRequest request) {
        AuthInputValidation.field("email", AccountInputErrors.email(request.email()));
        String email = request.email().strip();
        return transactions.execute(status -> {
            var pending = lockPending(id, email);
            if (pending.cancelledAt() != null || pending.completedAt() != null || !clock.instant().isBefore(pending.expiresAt())) {
                throw expired("Yêu cầu đã hết hạn");
            }
            if (pending.verifiedAt() != null) { throw new ApiException(ErrorCode.CONFLICT, "Email đã được xác minh."); }
            if (repository.emailExists(email)) { throw conflict("email", "Email đã được đăng ký"); }
            int cooldown = email.equalsIgnoreCase(pending.email()) ? 60 : 30;
            checkRegistrationLimit(id, cooldown);
            checkSendLimit(email, cooldown);
            repository.updateEmail(id, email);
            Instant now = clock.instant();
            sendCode(id, email, now);
            return challenge(id, email, pending.expiresAt(), now);
        });
    }

    private void checkUnique(String username, String email) {
        if (repository.usernameExists(username)) { throw conflict("username", "Tên đăng nhập đã được đăng ký."); }
        if (repository.emailExists(email)) { throw conflict("email", "Email đã được đăng ký"); }
    }

    private static ApiException conflict(String field, String message) {
        return new ApiException(ErrorCode.CONFLICT, message, List.of(new FieldError(field, "CONFLICT", message)), null);
    }

    private void checkRegistrationLimit(UUID id, int cooldown) {
        Instant now = clock.instant();
        repository.latestCode(id).ifPresent(code -> waitUntil(code.issuedAt().plusSeconds(cooldown)));
        if (repository.issuedForRegistration(id, now.minusSeconds(3600)) >= 5) {
            waitUntil(repository.nextRegistrationHour(id, now.minusSeconds(3600)).orElse(now).plusSeconds(3600));
        }
    }

    private void waitUntil(Instant next) {
        if (clock.instant().isBefore(next)) {
            throw ApiException.rateLimited("Chưa thể gửi mã. Vui lòng thử lại sau", Duration.between(clock.instant(), next));
        }
    }

    private void checkSendLimit(String email, int cooldown) {
        Instant now = clock.instant();
        repository.lastIssuedAt(email).ifPresent(last -> {
            Instant next = last.plusSeconds(cooldown);
            if (now.isBefore(next)) {
                throw ApiException.rateLimited("Vui lòng chờ trước khi yêu cầu mã mới.", Duration.between(now, next));
            }
        });
        if (repository.issuedSince(email, now.minusSeconds(3600)) >= 5) {
            waitUntil(repository.nextEmailHour(email, now.minusSeconds(3600)).orElse(now).plusSeconds(3600));
        }
    }

    private void sendCode(UUID id, String email, Instant now) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        repository.replaceCode(id, email, hasher.hash(code), now);
        var delivery = mail.sendPlainText(email, "[WhatsUp] Xác minh email đăng ký",
                "Mã xác minh của bạn: " + code + "\nMã có hiệu lực tối đa 10 phút và chỉ dùng cho yêu cầu đăng ký còn hạn.");
        if (!delivery.sent()) {
            throw new ApiException(ErrorCode.EMAIL_DELIVERY_FAILED, delivery.errorMessage());
        }
    }

    private static RegistrationChallengeResponse challenge(UUID id, String email, Instant expires, Instant issued) {
        Instant codeExpires = issued.plusSeconds(600).isBefore(expires) ? issued.plusSeconds(600) : expires;
        return new RegistrationChallengeResponse(id, email.substring(0, 1) + "***" + email.substring(email.indexOf('@')),
                expires, codeExpires, issued.plusSeconds(60));
    }

    private static ApiException expired(String message) { return new ApiException(ErrorCode.RESOURCE_EXPIRED, message); }
    private record Verification(VerifyRegistrationResponse response, ApiException error) {}
}
