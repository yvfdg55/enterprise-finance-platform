package com.example.platform.payment.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

class ConfiguredPaymentProviderSignatureVerifierTests {
    private static final byte[] SECRET = new byte[32];
    private static final String PROVIDER = "TEST_GATEWAY";
    private static final String EVENT_ID = "evt_123";
    private static final String DIGEST = "a".repeat(64);

    @Test
    void verifiesHmacOverCanonicalProviderEventAndPayloadDigest() {
        var verifier = verifier();

        assertTrue(verifier.verify(PROVIDER, EVENT_ID, DIGEST, signature(PROVIDER, EVENT_ID, DIGEST)));
    }

    @Test
    void rejectsUnknownProviderAndAnyTamperedSignedField() {
        var verifier = verifier();
        String valid = signature(PROVIDER, EVENT_ID, DIGEST);

        assertFalse(verifier.verify("OTHER_GATEWAY", EVENT_ID, DIGEST, valid));
        assertFalse(verifier.verify(PROVIDER, "evt_other", DIGEST, valid));
        assertFalse(verifier.verify(PROVIDER, EVENT_ID, "b".repeat(64), valid));
        assertFalse(verifier.verify(PROVIDER, EVENT_ID, DIGEST, "0".repeat(64)));
        assertFalse(verifier.verify(PROVIDER, EVENT_ID, DIGEST, "not-hex"));
    }

    @Test
    void rejectsMissingOrWeakSecretsAndDuplicateProvidersAtConfigurationTime() {
        assertThrows(IllegalArgumentException.class, () -> new ConfiguredPaymentProviderSignatureVerifier(""));
        assertThrows(IllegalArgumentException.class,
                () -> new ConfiguredPaymentProviderSignatureVerifier("TEST_GATEWAY=" + Base64.getEncoder()
                        .encodeToString(new byte[16])));
        String valid = Base64.getEncoder().encodeToString(SECRET);
        assertThrows(IllegalArgumentException.class,
                () -> new ConfiguredPaymentProviderSignatureVerifier(
                        "TEST_GATEWAY=" + valid + ";TEST_GATEWAY=" + valid));
    }

    @Test
    void defaultVerifierRejectsAllCallbacks() {
        assertFalse(new DisabledPaymentProviderSignatureVerifier().verify(
                PROVIDER, EVENT_ID, DIGEST, signature(PROVIDER, EVENT_ID, DIGEST)));
    }

    private ConfiguredPaymentProviderSignatureVerifier verifier() {
        return new ConfiguredPaymentProviderSignatureVerifier(
                PROVIDER + "=" + Base64.getEncoder().encodeToString(SECRET));
    }

    private String signature(String provider, String eventId, String digest) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
            byte[] result = mac.doFinal((provider + "\n" + eventId + "\n" + digest)
                    .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(result);
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
