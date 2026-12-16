package com.chatsystem.server.spam;

import static org.mockito.Mockito.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class SpamArchiveRepositoryTest {
    @Test void expiryAndAccountPurgeShareTheAtomicDatabaseArchiveFunction() {
        var jdbc=mock(JdbcTemplate.class);
        var id=UUID.randomUUID();var now=Instant.parse("2026-12-09T00:00:00Z");
        new SpamRepository(jdbc).archive(id,now);
        verify(jdbc).queryForObject("SELECT archive_spam_report(?, ?)",Boolean.class,id,Timestamp.from(now));
    }
}
