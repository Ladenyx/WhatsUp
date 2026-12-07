package com.chatsystem.server.auth;

import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Central User Client throttle; closing or reopening a client does not reset it. */
@Component
public final class LoginAttemptLimiter {
    private record Attempts(int failures, int round, Instant lockedUntil, Instant updatedAt) {}
    private final ConcurrentHashMap<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final Clock clock;
    private Instant nextCleanup = Instant.EPOCH;
    @Value("${chatsystem.auth.login-reset-after-seconds:86400}") private long resetAfter = 86400;
    @Value("${chatsystem.auth.login-first-attempts:5}") private int firstAttempts = 5;
    @Value("${chatsystem.auth.login-later-attempts:3}") private int laterAttempts = 3;
    @Value("${chatsystem.auth.login-first-lock-seconds:180}") private long firstLock = 180;
    @Value("${chatsystem.auth.login-second-lock-seconds:360}") private long secondLock = 360;
    @Value("${chatsystem.auth.login-later-lock-seconds:900}") private long laterLock = 900;

    public LoginAttemptLimiter(Clock clock) { this.clock = clock; }

    public void check(String username) {
        cleanup();
        Attempts state = attempts.get(key(username));
        if (state != null && clock.instant().isBefore(state.lockedUntil())) { throw blocked(state); }
    }

    public void failed(String username) {
        cleanup();
        Attempts state = attempts.compute(key(username), (key, previous) -> {
            var current = previous == null ? new Attempts(0, 0, Instant.EPOCH, clock.instant()) : previous;
            if (clock.instant().isBefore(current.lockedUntil())) { return current; }
            int failures = current.failures() + 1;
            int limit = current.round() == 0 ? firstAttempts : laterAttempts;
            if (failures < limit) { return new Attempts(failures, current.round(), current.lockedUntil(), clock.instant()); }
            long seconds = current.round() == 0 ? firstLock : current.round() == 1 ? secondLock : laterLock;
            return new Attempts(0, current.round() + 1, clock.instant().plusSeconds(seconds), clock.instant());
        });
        if (clock.instant().isBefore(state.lockedUntil())) { throw blocked(state); }
    }

    private synchronized void cleanup() {
        Instant now = clock.instant();
        if (now.isBefore(nextCleanup)) { return; }
        attempts.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().lockedUntil())
                && !now.isBefore(entry.getValue().updatedAt().plusSeconds(resetAfter)));
        nextCleanup = now.plusSeconds(60);
    }

    int entryCount() { return attempts.size(); }

    public void succeeded(String username) { attempts.remove(key(username)); }
    private ApiException blocked(Attempts state) {
        return ApiException.rateLimited("Tạm khóa đăng nhập do thử sai. Vui lòng thử lại sau.", Duration.between(clock.instant(), state.lockedUntil()));
    }
    private static String key(String username) { return username.strip().toLowerCase(Locale.ROOT); }
}
