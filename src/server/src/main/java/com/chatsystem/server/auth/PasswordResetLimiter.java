package com.chatsystem.server.auth;

import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Uniform public throttle. Username buckets exist even for absent/locked accounts (Issue #82). */
@Component
public final class PasswordResetLimiter {
    private final Map<String, Deque<Instant>> requests = new HashMap<>();
    private final Clock clock;
    public PasswordResetLimiter(Clock clock) { this.clock = clock; }

    public synchronized void acquire(String username, String email) {
        Instant now = clock.instant();
        requests.values().forEach(times -> times.removeIf(time -> !time.isAfter(now.minusSeconds(3600))));
        requests.values().removeIf(Deque::isEmpty);
        String accountKey = "account:" + username.strip().toLowerCase(Locale.ROOT);
        String pairKey = accountKey + ":email:" + email.strip().toLowerCase(Locale.ROOT);
        for (String key : List.of(accountKey, pairKey)) {
            var times = requests.get(key);
            if (times == null || times.isEmpty()) { continue; }
            Instant next = times.getLast().plusSeconds(60);
            if (times.size() >= 5 && times.getFirst().plusSeconds(3600).isAfter(next)) {
                next = times.getFirst().plusSeconds(3600);
            }
            if (now.isBefore(next)) {
                throw ApiException.rateLimited("Thử lại sau", Duration.between(now, next));
            }
        }
        for (String key : List.of(accountKey, pairKey)) {
            requests.computeIfAbsent(key, ignored -> new ArrayDeque<>()).addLast(now);
        }
    }
}
