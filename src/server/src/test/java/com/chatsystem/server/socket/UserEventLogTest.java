package com.chatsystem.server.socket;

import static org.assertj.core.api.Assertions.assertThat;

import com.chatsystem.common.dto.messaging.SyncEventsResponse;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.config.ChatServerProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserEventLogTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-28T05:00:00Z"), ZoneOffset.UTC);

    @Test
    void acceptsNullableDtoFieldsAndKeepsSnapshotImmutable() {
        UserEventLog log = new UserEventLog(new ChatServerProperties(null, null, null), FIXED_CLOCK);
        var payload = new java.util.HashMap<String, Object>();
        payload.put("contentPlain", "hello");
        payload.put("contentCipher", null);
        var event = log.append(UUID.randomUUID(), SocketEventType.MESSAGE_CREATED, null, payload);
        payload.put("contentPlain", "changed");
        assertThat(event.payload()).containsEntry("contentPlain", "hello").containsEntry("contentCipher", null);
    }

    @Test
    void assignsMonotonicSequenceAndFiltersUnauthorizedEvents() {
        ChatServerProperties props = new ChatServerProperties(
                new ChatServerProperties.SocketProperties("127.0.0.1", 0, 10, 25, 60, 10, 10),
                null,
                null
        );
        UserEventLog log = new UserEventLog(props, FIXED_CLOCK);
        UUID userId = UUID.randomUUID();

        SocketEvent<Map<String, Object>> e1 = log.append(userId, SocketEventType.MESSAGE_CREATED, null, Map.of("allow", true, "n", 1));
        SocketEvent<Map<String, Object>> e2 = log.append(userId, SocketEventType.MESSAGE_CREATED, null, Map.of("allow", false, "n", 2));
        SocketEvent<Map<String, Object>> e3 = log.append(userId, SocketEventType.FRIEND_REQUEST_CREATED, null, Map.of("allow", true, "n", 3));

        assertThat(e1.seq()).isEqualTo(1L);
        assertThat(e2.seq()).isEqualTo(2L);
        assertThat(e3.seq()).isEqualTo(3L);
        assertThat(log.latestSeq(userId)).isEqualTo(3L);

        SyncEventsResponse page = log.fetchAfter(
                userId,
                0L,
                200,
                event -> Boolean.TRUE.equals(event.payload().get("allow"))
        );
        assertThat(page.fullResyncRequired()).isFalse();
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextSeq()).isEqualTo(3L);
        assertThat(page.latestSeq()).isEqualTo(3L);
        assertThat(page.events()).extracting(SocketEvent::seq).containsExactly(1L, 3L);
    }

    @Test
    void flagsFullResyncWhenClientSeqIsEvictedOrAhead() {
        ChatServerProperties props = new ChatServerProperties(
                new ChatServerProperties.SocketProperties("127.0.0.1", 0, 10, 25, 60, 10, 2),
                null,
                null
        );
        UserEventLog log = new UserEventLog(props, FIXED_CLOCK);
        UUID userId = UUID.randomUUID();

        log.append(userId, SocketEventType.MESSAGE_CREATED, null, Map.of("n", 1));
        log.append(userId, SocketEventType.MESSAGE_CREATED, null, Map.of("n", 2));
        log.append(userId, SocketEventType.MESSAGE_CREATED, null, Map.of("n", 3));

        SyncEventsResponse evicted = log.fetchAfter(userId, 0L, 200, ignored -> true);
        assertThat(evicted.fullResyncRequired()).isTrue();
        assertThat(evicted.events()).isEmpty();
        assertThat(evicted.latestSeq()).isEqualTo(3L);

        SyncEventsResponse ahead = log.fetchAfter(userId, 99L, 200, ignored -> true);
        assertThat(ahead.fullResyncRequired()).isTrue();
        assertThat(ahead.nextSeq()).isEqualTo(3L);
    }
}
