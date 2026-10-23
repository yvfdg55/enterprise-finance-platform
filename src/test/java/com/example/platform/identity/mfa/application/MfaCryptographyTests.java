package com.example.platform.identity.mfa.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.bastiaanjansen.otp.CounterStorage;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import org.junit.jupiter.api.Test;

class MfaCryptographyTests {

    @Test
    void encryptedSecretIsBoundToUserAndCanBeReadDuringKeyRotation() {
        String oldKey = randomBase64Key();
        String newKey = randomBase64Key();
        UUID userId = UUID.randomUUID();
        String secret = new String(SecretGenerator.generate(), java.nio.charset.StandardCharsets.US_ASCII);

        MfaSecretCipher oldCipher = new MfaSecretCipher(new MfaKeyRing("old=" + oldKey, "old"));
        String ciphertext = oldCipher.encrypt(userId, secret);
        assertTrue(ciphertext.startsWith("v1.old."));
        assertFalse(ciphertext.contains(secret));
        assertEquals(secret, oldCipher.decrypt(userId, ciphertext));

        MfaSecretCipher rotatedCipher = new MfaSecretCipher(
                new MfaKeyRing("old=" + oldKey + ";new=" + newKey, "new"));
        assertEquals(secret, rotatedCipher.decrypt(userId, ciphertext));
        assertTrue(rotatedCipher.encrypt(userId, secret).startsWith("v1.new."));
        assertThrows(MfaEncryptionUnavailableException.class,
                () -> rotatedCipher.decrypt(UUID.randomUUID(), ciphertext));
    }

    @Test
    void missingKeyFailsClosedInsteadOfPersistingAnUnencryptedSecret() {
        MfaSecretCipher cipher = new MfaSecretCipher(new MfaKeyRing("", ""));
        String secret = new String(SecretGenerator.generate(), java.nio.charset.StandardCharsets.US_ASCII);
        assertThrows(MfaEncryptionUnavailableException.class,
                () -> cipher.encrypt(UUID.randomUUID(), secret));
    }

    @Test
    void totpRejectsCodesOutsideTheConfiguredWindowAndAcceptsEachCounterOnce() {
        String secret = new String(SecretGenerator.generate(), java.nio.charset.StandardCharsets.US_ASCII);
        Instant now = Instant.parse("2026-10-23T04:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        AtomicLong lastCounter = new AtomicLong(-1);
        CounterStorage counterStorage = counter -> {
            long previous = lastCounter.get();
            if (counter <= previous) {
                return false;
            }
            return lastCounter.compareAndSet(previous, counter);
        };
        TOTPGenerator verifier = new TOTPGenerator.Builder(secret)
                .withPeriod(Duration.ofSeconds(30))
                .withClock(clock)
                .withCounterStorage(counterStorage)
                .build();
        TOTPGenerator generator = new TOTPGenerator.Builder(secret)
                .withPeriod(Duration.ofSeconds(30))
                .withClock(clock)
                .build();

        String current = generator.now();
        assertTrue(verifier.verify(current, 1));
        assertFalse(verifier.verify(current, 1));
        boolean expiredRejected = false;
        for (int seconds = 120; seconds < 900; seconds += 30) {
            String expired = generator.at(now.minusSeconds(seconds));
            if (!generator.verify(expired, 1)) {
                expiredRejected = true;
                break;
            }
        }
        assertTrue(expiredRejected);
    }

    private String randomBase64Key() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
