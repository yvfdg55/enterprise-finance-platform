package com.example.platform.identity.api;

import java.time.Instant;

public record MfaChallengeResponse(String challengeId, Instant expiresAt) {
}
