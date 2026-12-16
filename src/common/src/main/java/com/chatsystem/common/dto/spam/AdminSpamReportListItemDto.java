package com.chatsystem.common.dto.spam;

import com.chatsystem.common.domain.SpamReviewStatus;
import java.time.Instant;
import java.util.UUID;

/** Admin-only spam snapshot metadata (DEC-10). */
public record AdminSpamReportListItemDto(UUID reportId, SpamReportUserDto reporter, SpamReportUserDto reportedUser, Instant receivedAt, SpamReviewStatus reviewStatus) {
}
