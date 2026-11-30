package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.auth.RegistrationRequest;
import com.chatsystem.server.api.ApiException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Service;

/** Creates a regular user directly, without treating the supplied email as verified. */
@Service
public class AuthRegistrationService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final AuthAccountRepository accountRepository;
    private final PasswordHasher passwordHasher;
    private final Clock clock;

    public AuthRegistrationService(AuthAccountRepository accountRepository, PasswordHasher passwordHasher, Clock clock) {
        this.accountRepository = accountRepository;
        this.passwordHasher = passwordHasher;
        this.clock = clock;
    }

    public void register(RegistrationRequest request) {
        if (request == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin đăng ký.");
        }
        RegistrationProfile profile = RegistrationProfile.from(request, LocalDate.now(clock.withZone(BUSINESS_ZONE)));
        if (!validPassword(request.password())) {
            throw ApiException.validation("password", "VALIDATION_FAILED",
                    "Mật khẩu phải có 8–128 ký tự, gồm chữ hoa, chữ thường, chữ số và ký tự đặc biệt.");
        }
        String passwordHash = passwordHasher.hash(request.password());
        if (!accountRepository.insertRegisteredUser(profile, passwordHash)) {
            throw new ApiException(ErrorCode.CONFLICT, "Tên đăng nhập hoặc email đã được sử dụng.");
        }
    }

    private static boolean validPassword(String password) {
        return password != null && password.length() >= 8 && password.length() <= 128
                && password.chars().anyMatch(c -> c >= 'A' && c <= 'Z')
                && password.chars().anyMatch(c -> c >= 'a' && c <= 'z')
                && password.chars().anyMatch(c -> c >= '0' && c <= '9')
                && password.chars().anyMatch(c -> c >= '!' && c <= '~' && !Character.isLetterOrDigit(c));
    }
}
