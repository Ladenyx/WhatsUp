package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.auth.RegistrationRequest;
import com.chatsystem.server.api.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class AuthRegistrationServiceTest {
    private static final String PASSWORD = "Signup@123";
    private final AuthAccountRepository repository = mock(AuthAccountRepository.class);
    private final PasswordHasher passwordHasher = new Pbkdf2PasswordHasher();
    private final AuthRegistrationService service = new AuthRegistrationService(repository, passwordHasher,
            Clock.fixed(Instant.parse("2026-11-30T16:30:00Z"), ZoneOffset.UTC));

    @Test
    void registrationTrimsProfileAndPersistsOnlyAHashedPassword() {
        LocalDate birth = LocalDate.of(2000, 4, 21);
        when(repository.insertRegisteredUser(any(), anyString())).thenAnswer(invocation -> {
            RegistrationProfile profile = invocation.getArgument(0);
            String hash = invocation.getArgument(1);
            assertThat(profile).isEqualTo(new RegistrationProfile(
                    "demo_user", "demo@example.test", "Nguyễn Văn An", "Hà Nội", birth, Gender.OTHER));
            assertThat(hash).isNotEqualTo(PASSWORD);
            assertThat(passwordHasher.matches(PASSWORD, hash)).isTrue();
            return true;
        });

        service.register(new RegistrationRequest(
                " demo_user ", PASSWORD, " demo@example.test ", " Nguyễn Văn An ", " Hà Nội ", birth, Gender.OTHER));
    }

    @Test
    void repositoryDuplicateBecomesConflictWithoutDisclosure() {
        when(repository.insertRegisteredUser(any(), anyString())).thenReturn(false);

        ApiException error = catchThrowableOfType(
                () -> service.register(new RegistrationRequest(
                        "demo_user", PASSWORD, "demo@example.test", "Name", null, null, null)),
                ApiException.class);

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(error.getMessage()).doesNotContain(PASSWORD, "demo@example.test");
    }

    @ParameterizedTest
    @MethodSource("invalidInputs")
    void invalidFieldsAreRejectedBeforeDatabaseWrites(InvalidInput input) {
        ApiException error = catchThrowableOfType(() -> service.register(input.request()), ApiException.class);

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(error.getDetails()).hasSize(1);
        assertThat(error.getDetails().getFirst().field()).isEqualTo(input.field());
        verifyNoInteractions(repository);
    }

    private static Stream<InvalidInput> invalidInputs() {
        return Stream.of(
                new InvalidInput("username", new RegistrationRequest(
                        "short", PASSWORD, "demo@example.test", "Name", null, null, null)),
                new InvalidInput("password", new RegistrationRequest(
                        "demo_user", "weak", "demo@example.test", "Name", null, null, null)),
                new InvalidInput("password", new RegistrationRequest(
                        "demo_user", "ABCDabcd12", "demo@example.test", "Name", null, null, null)),
                new InvalidInput("email", new RegistrationRequest(
                        "demo_user", PASSWORD, "bad@@example.test", "Name", null, null, null)),
                new InvalidInput("fullName", new RegistrationRequest(
                        "demo_user", PASSWORD, "demo@example.test", "   ", null, null, null)),
                new InvalidInput("dateOfBirth", new RegistrationRequest(
                        "demo_user", PASSWORD, "demo@example.test", "Name", null, LocalDate.of(2026, 12, 1), null)));
    }

    private record InvalidInput(String field, RegistrationRequest request) {}
}
