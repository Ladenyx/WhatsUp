package com.chatsystem.server.auth;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.server.api.ApiException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Short-lived capabilities, never application sessions. Restarting the server invalidates them. */
@Component
public final class PreSessionTokenStore {
    public enum Purpose { REGISTRATION_COMPLETE, ACCOUNT_EMAIL, FORCE_PASSWORD_CHANGE }
    public record Grant(Purpose purpose, UUID subjectId, String email, Instant expiresAt) {}
    private final ConcurrentHashMap<String, Grant> grants = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    public PreSessionTokenStore(Clock clock) {
        this.clock = clock;
    }

    public String issue(Purpose purpose, UUID subjectId, String email, Instant expiresAt) {
        grants.entrySet().removeIf(entry -> !clock.instant().isBefore(entry.getValue().expiresAt()));
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        grants.put(SessionTokenHasher.sha256Hex(token), new Grant(purpose, subjectId, email, expiresAt));
        return token;
    }

    public Grant require(String token, Purpose purpose, UUID subjectId) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Thiếu quyền chuyển tiếp hợp lệ.");
        }
        Grant grant = grants.get(SessionTokenHasher.sha256Hex(token));
        if (grant == null || grant.purpose() != purpose || (subjectId != null && !subjectId.equals(grant.subjectId()))) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Quyền chuyển tiếp không hợp lệ.");
        }
        if (!clock.instant().isBefore(grant.expiresAt())) {
            forget(token);
            throw new ApiException(purpose == Purpose.REGISTRATION_COMPLETE ? ErrorCode.RESOURCE_EXPIRED : ErrorCode.TRANSITION_TOKEN_EXPIRED,
                    "Quyền chuyển tiếp đã hết hạn.");
        }
        return grant;
    }

    public void forget(String token) {
        grants.remove(SessionTokenHasher.sha256Hex(token));
    }
}
