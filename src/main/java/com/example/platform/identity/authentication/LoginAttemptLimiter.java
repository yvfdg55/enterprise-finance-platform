package com.example.platform.identity.authentication;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LoginAttemptLimiter {

    private final int maxAttempts;
    private final Duration window;
    private final int maxTrackedClients;
    private final Clock clock;
    private final Map<String, AttemptWindow> attemptsByClient = new LinkedHashMap<>();

    @Autowired
    public LoginAttemptLimiter(
            @Value("${identity.auth.rate-limit.max-attempts:5}") int maxAttempts,
            @Value("${identity.auth.rate-limit.window:1m}") Duration window,
            @Value("${identity.auth.rate-limit.max-tracked-clients:10000}") int maxTrackedClients) {
        this(maxAttempts, window, maxTrackedClients, Clock.systemUTC());
    }

    LoginAttemptLimiter(int maxAttempts, Duration window, int maxTrackedClients, Clock clock) {
        if (maxAttempts < 1 || window.isNegative() || window.isZero() || maxTrackedClients < 1) {
            throw new IllegalArgumentException("Login rate-limit settings must be positive");
        }
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.maxTrackedClients = maxTrackedClients;
        this.clock = Objects.requireNonNull(clock);
    }

    public synchronized boolean tryAcquire(String clientAddress) {
        if (clientAddress == null || clientAddress.isBlank()) {
            return false;
        }
        Instant now = clock.instant();
        removeExpired(now);

        AttemptWindow current = attemptsByClient.get(clientAddress);
        if (current == null) {
            if (attemptsByClient.size() >= maxTrackedClients) {
                return false;
            }
            attemptsByClient.put(clientAddress, new AttemptWindow(now, 1));
            return true;
        }
        if (!now.isBefore(current.startedAt().plus(window))) {
            attemptsByClient.put(clientAddress, new AttemptWindow(now, 1));
            return true;
        }
        if (current.attempts() >= maxAttempts) {
            return false;
        }
        attemptsByClient.put(clientAddress, new AttemptWindow(current.startedAt(), current.attempts() + 1));
        return true;
    }

    private void removeExpired(Instant now) {
        Iterator<Map.Entry<String, AttemptWindow>> iterator = attemptsByClient.entrySet().iterator();
        while (iterator.hasNext()) {
            AttemptWindow attemptWindow = iterator.next().getValue();
            if (!now.isBefore(attemptWindow.startedAt().plus(window))) {
                iterator.remove();
            }
        }
    }

    private record AttemptWindow(Instant startedAt, int attempts) {
    }
}
