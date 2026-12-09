package com.chatsystem.common.dto.spam;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.domain.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class AdminSpamDtoTest {
    @Test void detailCopiesEvidenceAndSeparatesIdentities() {
        var reporter = new SpamReportUserDto(UUID.randomUUID(), "reporter", "Reporter", UserRole.USER, AccountStatus.ACTIVE);
        var target = new SpamReportUserDto(UUID.randomUUID(), "target", "Target", UserRole.USER, AccountStatus.LOCKED);
        var id = UUID.randomUUID();
        var summary = new AdminSpamReportListItemDto(id, reporter, target, Instant.EPOCH, SpamReviewStatus.PENDING);
        var evidence = new ArrayList<SpamEvidenceItemDto>();
        var detail = new AdminSpamReportDetailDto(summary, UUID.randomUUID(), "reason", evidence,
                new SpamReportReceiptDto(id, Instant.EPOCH, SpamReviewStatus.PENDING, null, null, null), List.of(target));
        assertNotEquals(detail.summary().reporter().id(), detail.summary().reportedUser().id());
        assertThrows(UnsupportedOperationException.class, () -> detail.evidence().clear());
    }
}
