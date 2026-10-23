package com.example.platform.identity.mfa.application;

import java.io.Serial;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MfaLoginChallengeService {
    private static final String SESSION_ATTRIBUTE = MfaLoginChallengeService.class.getName() + ".PENDING";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Clock clock;
    private final Duration ttl;

    public MfaLoginChallengeService(
            Clock clock,
            @Value("${identity.mfa.challenge-ttl:5m}") Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("MFA challenge lifetime must be positive and no longer than ten minutes");
        }
        this.clock = clock;
        this.ttl = ttl;
    }

    public IssuedChallenge issue(UUID userId, HttpServletRequest request) {
        byte[] randomId = new byte[32];
        RANDOM.nextBytes(randomId);
        String challengeId = Base64.getUrlEncoder().withoutPadding().encodeToString(randomId);
        Instant expiresAt = clock.instant().plus(ttl);
        request.getSession(true).setAttribute(
                SESSION_ATTRIBUTE, new PendingChallenge(userId, digest(challengeId), expiresAt));
        return new IssuedChallenge(challengeId, expiresAt);
    }

    public UUID validate(String challengeId, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            throw new MfaInvalidChallengeException();
        }
        Object value = session.getAttribute(SESSION_ATTRIBUTE);
        if (!(value instanceof PendingChallenge challenge)) {
            throw new MfaInvalidChallengeException();
        }
        if (!challenge.expiresAt().isAfter(clock.instant())) {
            session.removeAttribute(SESSION_ATTRIBUTE);
            throw new MfaInvalidChallengeException();
        }
        byte[] supplied = Base64.getUrlDecoder().decode(digest(challengeId));
        byte[] expected = Base64.getUrlDecoder().decode(challenge.challengeHash());
        if (!MessageDigest.isEqual(expected, supplied)) {
            throw new MfaInvalidChallengeException();
        }
        return challenge.userId();
    }

    public void consume(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(SESSION_ATTRIBUTE);
        }
    }

    private String digest(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable");
        }
    }

    public record IssuedChallenge(String challengeId, Instant expiresAt) {
    }

    private record PendingChallenge(UUID userId, String challengeHash, Instant expiresAt) implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
    }
}
