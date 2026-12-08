package com.chatsystem.common.dto.profile;

import com.chatsystem.common.domain.Gender;
import java.time.LocalDate;

/** Editable basic profile fields; neither target user ID nor username/email can be changed here. */
public record ProfileUpdateRequest(
        String fullName,
        String address,
        LocalDate dateOfBirth,
        Gender gender
) {
}
