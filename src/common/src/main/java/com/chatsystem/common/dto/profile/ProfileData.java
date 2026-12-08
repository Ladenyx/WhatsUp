package com.chatsystem.common.dto.profile;

import com.chatsystem.common.domain.Gender;
import java.time.LocalDate;

/** Current user's basic profile; username and email are read-only in the U-03 basic flow. */
public record ProfileData(
        String username,
        String email,
        String fullName,
        String address,
        LocalDate dateOfBirth,
        Gender gender
) {
}
