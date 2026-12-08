package com.chatsystem.server.profile;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.profile.ChangeEmailRequest;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.PasswordHasher;
import com.chatsystem.server.mail.EmailSender;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class ProfileEmailChangeServiceTest {
    private final ProfileEmailChangeService service = new ProfileEmailChangeService(mock(ProfileEmailChangeRepository.class),
            mock(ProfileSecurityService.class), mock(PasswordHasher.class), mock(EmailSender.class),
            mock(PlatformTransactionManager.class), Clock.systemUTC());

    @Test void rejectsMalformedEmailAndOtpWithFieldErrorsBeforeWriting() {
        for (String email : new String[] {null, "", "bad", "a".repeat(250) + "@example.test"}) {
            assertThatThrownBy(() -> service.request(null, new ChangeEmailRequest(email, "Current@123")))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getDetails()).anySatisfy(field -> assertThat(field.field()).isEqualTo("newEmail")));
        }
        for (String code : new String[] {null, "", "12345", "abcdef"}) {
            assertThatThrownBy(() -> service.verify(null, new VerifyEmailCodeRequest(code)))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getDetails()).anySatisfy(field -> assertThat(field.field()).isEqualTo("code")));
        }
    }
    @Test void requestSecretsAreRedactedWithoutConstructorValidation() {
        assertThat(new ChangeEmailRequest("new@example.test", "Secret@123").toString()).isEqualTo("[redacted]");
        assertThatCode(() -> new ChangeEmailRequest(null, null)).doesNotThrowAnyException();
    }
}
