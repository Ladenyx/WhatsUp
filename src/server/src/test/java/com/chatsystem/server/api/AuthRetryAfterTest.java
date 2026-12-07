package com.chatsystem.server.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class AuthRetryAfterTest {
    @Test void retryAfterRoundsUpRatherThanAllowingTheClientToRetryTooEarly() {
        var handler = new GlobalApiExceptionHandler(Clock.systemUTC());
        var response = handler.handleApiException(ApiException.rateLimited("Chờ", Duration.ofMillis(1500)), new MockHttpServletRequest());
        assertEquals("2", response.getHeaders().getFirst("Retry-After"));
    }
}
