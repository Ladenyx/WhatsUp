package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.mail.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;

/** Opt-in acceptance on a disposable database loaded with script/schema.sql. Never sends real mail. */
@EnabledIfEnvironmentVariable(named = "CHATSYSTEM_TEST_JDBC_URL", matches = ".+")
class RegistrationPostgresTest {
    private JdbcTemplate jdbc;
    private AuthRegistrationService service;
    private RegistrationRepository repository;
    private MutableClock clock;
    private FakeMail mail;
    private String username;
    private String email;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource(System.getenv("CHATSYSTEM_TEST_JDBC_URL"), "pr90test", "");
        jdbc = new JdbcTemplate(ds);
        repository = new RegistrationRepository(jdbc);
        clock = new MutableClock();
        mail = new FakeMail();
        service = new AuthRegistrationService(repository, new Pbkdf2PasswordHasher(), mail,
                new DataSourceTransactionManager(ds), new PreSessionTokenStore(clock), clock);
        username = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        email = username + "@example.test";
    }

    @Test
    void otpThenProfileCreatesExactlyOneVerifiedUserAndNoSession() {
        var pending = create();
        assertThat(countUsers()).isZero();
        var verified = service.verify(pending.registrationId(), new VerifyEmailCodeRequest(mail.code()));
        assertThat(countUsers()).isZero();
        var user = service.complete(pending.registrationId(), new CompleteRegistrationRequest(verified.completionToken(),
                "Test User", null, LocalDate.of(2000, 2, 29), null));
        assertThat(user.emailVerified()).isTrue();
        assertThat(countUsers()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=?", Integer.class, user.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT date_of_birth FROM users WHERE id=?", LocalDate.class, user.id()))
                .isEqualTo(LocalDate.of(2000, 2, 29));
        assertError(() -> service.complete(pending.registrationId(), new CompleteRegistrationRequest(verified.completionToken(), "Test", null, null, null)), ErrorCode.UNAUTHORIZED);
    }

    @Test
    void fifthWrongOtpPersistsInvalidationAndResendReplacesItWithoutExtendingRequest() {
        var pending = create();
        String previousCode = mail.code();
        String wrong = previousCode.equals("000000") ? "000001" : "000000";
        for (int attempt = 0; attempt < 5; attempt++) {
            assertError(() -> service.verify(pending.registrationId(), new VerifyEmailCodeRequest(wrong)), ErrorCode.VALIDATION_ERROR);
        }
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_verification_codes WHERE pending_registration_id=?", Integer.class,
                pending.registrationId())).isEqualTo(5);
        assertError(() -> service.verify(pending.registrationId(), new VerifyEmailCodeRequest(previousCode)), ErrorCode.RESOURCE_EXPIRED);
        assertError(() -> service.resend(pending.registrationId()), ErrorCode.RATE_LIMITED);
        clock.advance(60);
        assertThat(service.resend(pending.registrationId()).registrationExpiresAt()).isEqualTo(pending.registrationExpiresAt());
        assertThat(service.verify(pending.registrationId(), new VerifyEmailCodeRequest(mail.code())).completionToken()).isNotBlank();
        assertThat(countUsers()).isZero();
    }

    @Test
    void cancellationAndExpiryNeverCreateAnAccount() {
        var pending = create();
        service.cancel(pending.registrationId());
        assertError(() -> service.verify(pending.registrationId(), new VerifyEmailCodeRequest(mail.code())), ErrorCode.RESOURCE_EXPIRED);
        clock.advance(61);
        var another = create();
        clock.advance(1800);
        assertError(() -> service.verify(another.registrationId(), new VerifyEmailCodeRequest(mail.code())), ErrorCode.RESOURCE_EXPIRED);
        assertThat(countUsers()).isZero();
    }

    @Test
    void failedSmtpRollsBackCreationAndPreservesOldCodeOnFailedResend() {
        mail.fail = true;
        assertError(this::create, ErrorCode.EMAIL_DELIVERY_FAILED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pending_registrations WHERE email=?", Integer.class, email)).isZero();
        mail.fail = false;
        var pending = create();
        String original = mail.code();
        clock.advance(60);
        mail.fail = true;
        assertError(() -> service.resend(pending.registrationId()), ErrorCode.EMAIL_DELIVERY_FAILED);
        assertThat(service.verify(pending.registrationId(), new VerifyEmailCodeRequest(original)).completionToken()).isNotBlank();
    }

    @Test
    void successfulCompletionCancelsOtherAttemptsOnlyAfterEmailProofAndProfile() {
        var first = create();
        clock.advance(60);
        var second = create();
        assertThat(jdbc.queryForObject("SELECT cancelled_at FROM pending_registrations WHERE id=?", java.sql.Timestamp.class, first.registrationId())).isNull();
        var verified = service.verify(second.registrationId(), new VerifyEmailCodeRequest(mail.code()));
        assertThat(jdbc.queryForObject("SELECT cancelled_at FROM pending_registrations WHERE id=?", java.sql.Timestamp.class, first.registrationId())).isNull();
        service.complete(second.registrationId(), new CompleteRegistrationRequest(verified.completionToken(), "Test", null, null, null));
        assertThat(jdbc.queryForObject("SELECT cancelled_at FROM pending_registrations WHERE id=?", java.sql.Timestamp.class, first.registrationId())).isNotNull();
        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void sameUsernameCompletionRaceCannotCreateDuplicateUsers() throws Exception {
        var first = create();
        var v1 = service.verify(first.registrationId(), new VerifyEmailCodeRequest(mail.code()));
        var second = service.create(new CreateRegistrationRequest(username, "other_" + email, "Signup@123"));
        var v2 = service.verify(second.registrationId(), new VerifyEmailCodeRequest(mail.code()));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var tasks = List.of(executor.submit(() -> finishAfter(start, first.registrationId(), v1.completionToken())),
                    executor.submit(() -> finishAfter(start, second.registrationId(), v2.completionToken())));
            start.countDown();
            assertThat(tasks.get(0).get(10, TimeUnit.SECONDS) + tasks.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void changeEmailHonorsThirtySecondsInvalidatesOldOtpAndDoesNotExtendDeadline() {
        var first = create();
        clock.advance(29);
        assertError(() -> service.changeEmail(first.registrationId(), new ChangeRegistrationEmailRequest("new_" + email)), ErrorCode.RATE_LIMITED);
        clock.advance(1);
        var changed = service.changeEmail(first.registrationId(), new ChangeRegistrationEmailRequest("new_" + email));
        assertThat(changed.registrationExpiresAt()).isEqualTo(first.registrationExpiresAt());
        assertThat(jdbc.queryForObject("SELECT email FROM pending_registrations WHERE id=?", String.class, first.registrationId())).isEqualTo("new_" + email);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE pending_registration_id=? AND invalidated_at IS NOT NULL", Integer.class, first.registrationId())).isEqualTo(1);
        assertError(() -> service.resend(first.registrationId()), ErrorCode.RATE_LIMITED);
        clock.advance(60);
        service.resend(first.registrationId());
        var proof = service.verify(first.registrationId(), new VerifyEmailCodeRequest(mail.code()));
        var user = service.complete(first.registrationId(), new CompleteRegistrationRequest(proof.completionToken(), "Changed email", null, null, null));
        assertThat(user.email()).isEqualTo("new_" + email);
        service.cancel(first.registrationId());
        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void changingTargetsCannotBypassFiveCodesPerRequestInAnHour() {
        var first = create();
        for (int i = 1; i <= 4; i++) {
            clock.advance(30);
            service.changeEmail(first.registrationId(), new ChangeRegistrationEmailRequest(i + "_" + email));
        }
        clock.advance(30);
        assertError(() -> service.changeEmail(first.registrationId(), new ChangeRegistrationEmailRequest("sixth_" + email)), ErrorCode.RATE_LIMITED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE pending_registration_id=?", Integer.class, first.registrationId())).isEqualTo(5);
    }

    private int finishAfter(CountDownLatch start, UUID id, String token) throws Exception {
        start.await();
        try { service.complete(id, new CompleteRegistrationRequest(token, "Test", null, null, null)); return 1; }
        catch (ApiException error) { assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT); return 0; }
    }
    private RegistrationChallengeResponse create() { return service.create(new CreateRegistrationRequest(username, email, "Signup@123")); }
    private int countUsers() { return jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, username); }
    private static void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOf(ApiException.class).extracting(error -> ((ApiException) error).getErrorCode()).isEqualTo(expected);
    }
    private static final class FakeMail implements EmailSender {
        volatile String body;
        volatile boolean fail;
        public EmailDeliveryResult sendPlainText(String to, String subject, String text) {
            if (fail) { return EmailDeliveryResult.failed("Test SMTP failure"); }
            body = text; return EmailDeliveryResult.ok();
        }
        String code() { var match = Pattern.compile("[0-9]{6}").matcher(body); assertThat(match.find()).isTrue(); return match.group(); }
    }
    private static final class MutableClock extends Clock {
        private Instant now = Instant.now();
        void advance(long seconds) { now = now.plusSeconds(seconds); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        public Instant instant() { return now; }
    }
}
