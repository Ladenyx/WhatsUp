package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class LoginAttemptLimiterTest {
    @Test
    void appliesServerSideFiveThenThreeAttemptWindowsAndSuccessResetsThem() {
        var now = new AtomicReference<>(Instant.parse("2026-12-07T00:00:00Z"));
        Clock clock = new Clock() {
            public Instant instant() { return now.get(); }
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
        };
        var limiter = new LoginAttemptLimiter(clock);
        for (int i=0; i<4; i++) { limiter.failed("User_Name"); }
        assertRateLimited(() -> limiter.failed("user_name"));
        assertRateLimited(() -> limiter.check("USER_NAME"));
        now.updateAndGet(time -> time.plusSeconds(180));
        limiter.check("user_name");
        limiter.failed("user_name"); limiter.failed("user_name");
        assertRateLimited(() -> limiter.failed("user_name"));
        now.updateAndGet(time -> time.plusSeconds(360));
        limiter.check("user_name"); limiter.succeeded("user_name");
        for (int i=0; i<4; i++) { limiter.failed("user_name"); }
        assertRateLimited(() -> limiter.failed("user_name"));
    }
    @Test
    void cleansStaleEntriesAndReportsExactRemainingLock() {
        var now = new AtomicReference<>(Instant.parse("2026-12-07T00:00:00Z"));
        Clock clock = new Clock() {
            public Instant instant() { return now.get(); }
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
        };
        var limiter = new LoginAttemptLimiter(clock);
        limiter.failed("stale_user");
        for (int i = 0; i < 4; i++) { limiter.failed("locked_user"); }
        assertRateLimited(() -> limiter.failed("locked_user"));
        now.updateAndGet(time -> time.plusMillis(1500));
        assertThatThrownBy(() -> limiter.check("locked_user")).isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getRetryAfter()).isEqualTo(Duration.ofMillis(178500)));
        assertThat(limiter.entryCount()).isEqualTo(2);
        now.updateAndGet(time -> time.plusSeconds(86400));
        limiter.check("new_user");
        assertThat(limiter.entryCount()).isZero();
    }

    private static void assertRateLimited(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getErrorCode()).isEqualTo(ErrorCode.RATE_LIMITED);
    }
}
