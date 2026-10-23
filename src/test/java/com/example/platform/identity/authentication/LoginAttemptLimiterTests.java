package com.example.platform.identity.authentication;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class LoginAttemptLimiterTests {

    @Test
    void limitsBySourceAddressAndReopensAfterWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(2, Duration.ofMinutes(1), 10, clock);

        assertTrue(limiter.tryAcquire("192.0.2.10"));
        assertTrue(limiter.tryAcquire("192.0.2.10"));
        assertFalse(limiter.tryAcquire("192.0.2.10"));
        assertTrue(limiter.tryAcquire("192.0.2.11"));

        clock.advance(Duration.ofMinutes(1));
        assertTrue(limiter.tryAcquire("192.0.2.10"));
    }

    @Test
    void capsTrackedClientAddressesAndRecoversAfterExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, Duration.ofSeconds(10), 1, clock);

        assertTrue(limiter.tryAcquire("192.0.2.20"));
        assertFalse(limiter.tryAcquire("192.0.2.21"));
        clock.advance(Duration.ofSeconds(10));
        assertTrue(limiter.tryAcquire("192.0.2.21"));
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> instant;

        private MutableClock(Instant instant) {
            this.instant = new AtomicReference<>(instant);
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

        private void advance(Duration duration) {
            instant.updateAndGet(value -> value.plus(duration));
        }
    }
}
