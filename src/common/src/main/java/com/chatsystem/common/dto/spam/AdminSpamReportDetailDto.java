package com.chatsystem.common.dto.spam;

import java.util.List;
import java.util.UUID;

/** Admin-only spam snapshot metadata (DEC-10). */
public record AdminSpamReportDetailDto(AdminSpamReportListItemDto summary, UUID conversationId, String reason,
        List<SpamEvidenceItemDto> evidence, SpamReportReceiptDto receipt, List<SpamReportUserDto> senders) {

    public AdminSpamReportDetailDto {
        evidence = List.copyOf(evidence);
        senders = List.copyOf(senders);
    }
}
