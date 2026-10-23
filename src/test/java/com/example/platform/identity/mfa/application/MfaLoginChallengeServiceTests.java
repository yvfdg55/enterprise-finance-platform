package com.example.platform.identity.mfa.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class MfaLoginChallengeServiceTests {

    @Test
    void challengeIsBoundToRandomIdAndExpires() {
        MutableClock clock = new MutableClock(Instant.parse("2026-10-23T04:00:00Z"));
        MfaLoginChallengeService service = new MfaLoginChallengeService(clock, Duration.ofSeconds(30));
        MockHttpServletRequest request = new MockHttpServletRequest();
        UUID userId = UUID.randomUUID();
        var issued = service.issue(userId, request);

        assertEquals(userId, service.validate(issued.challengeId(), request));
        assertThrows(MfaInvalidChallengeException.class,
                () -> service.validate("A".repeat(43), request));
        clock.advance(Duration.ofSeconds(30));
        assertThrows(MfaInvalidChallengeException.class,
                () -> service.validate(issued.challengeId(), request));

        HttpSession session = request.getSession(false);
        assertNull(session.getAttribute(MfaLoginChallengeService.class.getName() + ".PENDING"));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant;

        private MutableClock(Instant initial) {
            this.instant = new AtomicReference<>(initial);
        }

        void advance(Duration duration) {
            instant.updateAndGet(value -> value.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant.get();
        }
    }
}
