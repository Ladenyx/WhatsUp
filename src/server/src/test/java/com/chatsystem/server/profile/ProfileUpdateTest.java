package com.chatsystem.server.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.server.api.ApiException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ProfileUpdateTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    @Test
    void validatesAndNormalizesFields() {
        var result = ProfileUpdate.validate(new ProfileUpdateRequest("  Alice  ", "  Town ", null, Gender.FEMALE), TODAY);
        assertEquals("Alice", result.fullName());
        assertEquals("Town", result.address());
        assertEquals(Gender.FEMALE, result.gender());
    }

    @Test
    void normalizesUnicodeWhitespaceLikeTheProfileForm() {
        var result = ProfileUpdate.validate(
                new ProfileUpdateRequest("\u00a0Alice\u0085", "\u2007Town\u202f", null, Gender.OTHER), TODAY);
        assertEquals("Alice", result.fullName());
        assertEquals("Town", result.address());
    }

    @Test
    void rejectsUnicodeWhitespaceOnlyName() {
        assertInvalid("fullName", new ProfileUpdateRequest("\u00a0\u2007\u0085", null, null, Gender.MALE));
    }

    @Test
    void acceptsCodePointBoundariesAndNormalizesEmptyAddress() {
        String name = "\ud83d\ude00".repeat(100);
        String address = "\ud83d\ude00".repeat(255);
        var result = ProfileUpdate.validate(new ProfileUpdateRequest(name, address, TODAY, Gender.OTHER), TODAY);
        assertEquals(name, result.fullName());
        assertEquals(address, result.address());
        assertNull(ProfileUpdate.validate(new ProfileUpdateRequest("Alice", "  ", null, Gender.FEMALE), TODAY).address());
    }

    @Test
    void keepsOptionalBirthdayAndGenderUnsetWithoutAssigningDefaults() {
        var result = ProfileUpdate.validate(new ProfileUpdateRequest("Alice", null, null, null), TODAY);
        assertNull(result.address());
        assertNull(result.dateOfBirth());
        assertNull(result.gender());
    }

    @Test
    void rejectsMissingBlankOrOversizedNameAndAddress() {
        assertInvalid("fullName", null);
        assertInvalid("fullName", new ProfileUpdateRequest(null, null, null, Gender.OTHER));
        assertInvalid("fullName", new ProfileUpdateRequest(" ", null, null, Gender.OTHER));
        assertInvalid("fullName", new ProfileUpdateRequest("a".repeat(101), null, null, Gender.OTHER));
        assertInvalid("address", new ProfileUpdateRequest("Alice", "a".repeat(256), null, Gender.OTHER));
    }

    @Test
    void rejectsNullCharactersInTextFields() {
        assertInvalid("fullName", new ProfileUpdateRequest("Alice\0", null, null, Gender.OTHER));
        assertInvalid("address", new ProfileUpdateRequest("Alice", "Town\0", null, Gender.OTHER));
    }

    @Test
    void rejectsFutureDateAndYearZero() {
        assertInvalid("dateOfBirth", new ProfileUpdateRequest("Alice", null, TODAY.plusDays(1), Gender.OTHER));
        assertInvalid("dateOfBirth", new ProfileUpdateRequest("Alice", null, LocalDate.of(0, 1, 1), Gender.OTHER));
    }

    private static void assertInvalid(String field, ProfileUpdateRequest request) {
        ApiException failure = assertThrows(ApiException.class, () -> ProfileUpdate.validate(request, TODAY));
        assertEquals(ErrorCode.VALIDATION_ERROR, failure.getErrorCode());
        assertEquals(field, failure.getDetails().getFirst().field());
    }
}
