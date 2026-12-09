package com.chatsystem.common.dto.spam;

import com.chatsystem.common.domain.*;
import java.util.UUID;

/** Admin-only spam snapshot metadata (DEC-10). */
public record SpamReportUserDto(UUID id, String username, String fullName, UserRole role, AccountStatus status) {
}
