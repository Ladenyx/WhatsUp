package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import org.junit.jupiter.api.Test;

class PasswordResetLimiterTest {
    @Test void cooldownAndHourlyBudgetApplyRegardlessOfAccountExistenceAndEmail() {
        var clock = new MutableClock();
        var limiter = new PasswordResetLimiter(clock);
        for (int i = 0; i < 5; i++) {
            limiter.acquire(" KNOWN01 ", "one@example.test");
            limiter.acquire("unknown01", "one@example.test");
            for (String username : new String[] {"known01", "UNKNOWN01"}) {
                assertThatThrownBy(() -> limiter.acquire(username, "different@example.test"))
                        .isInstanceOfSatisfying(ApiException.class, failure -> {
                            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RATE_LIMITED);
                            assertThat(failure.getRetryAfter()).isPositive();
                        });
            }
            clock.now = clock.now.plusSeconds(60);
        }
        assertThatThrownBy(() -> limiter.acquire("known01", "another@example.test")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> limiter.acquire("unknown01", "another@example.test")).isInstanceOf(ApiException.class);
        clock.now = clock.now.plusSeconds(3600);
        assertThatCode(() -> limiter.acquire("known01", "one@example.test")).doesNotThrowAnyException();
    }
    @Test void temporaryPasswordDtoDoesNotValidateOrExposeCredentials() {
        assertThat(new VerifyTemporaryPasswordRequest("alice01", "Secret@123").toString()).isEqualTo("[redacted]");
        assertThatCode(() -> new VerifyTemporaryPasswordRequest(null, null)).doesNotThrowAnyException();
    }
    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
