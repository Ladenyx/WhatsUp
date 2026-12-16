package com.chatsystem.server.spam;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SpamHistoryAccessTest {
    @Test void leavingGroupDoesNotRemoveTheRightToReportPreviouslyReadableHistory() {
        Instant left=Instant.parse("2026-12-09T00:00:00Z");
        assertTrue(SpamRepository.canReadHistory(left.minusSeconds(1),left));
        assertTrue(SpamRepository.canReadHistory(left,left));
        assertFalse(SpamRepository.canReadHistory(left.plusNanos(1000),left));
        assertTrue(SpamRepository.canReadHistory(left.plusSeconds(1),null));
    }
}
