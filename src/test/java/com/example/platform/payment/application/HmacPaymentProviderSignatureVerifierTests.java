package com.example.platform.payment.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

class HmacPaymentProviderSignatureVerifierTests {
    private static final byte[] SECRET = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);
    private static final String SECRET_BASE64 = Base64.getEncoder().encodeToString(SECRET);

    @Test
    void acceptsSignatureForCanonicalCallbackMessage() throws Exception {
        var verifier = new HmacPaymentProviderSignatureVerifier("TEST=" + SECRET_BASE64);
        String signature = sign("TEST", "event-1", "a".repeat(64));

        assertTrue(verifier.verify("TEST", "event-1", "a".repeat(64), signature));
    }

    @Test
    void rejectsTamperedMessageUnknownProviderAndMalformedSignature() throws Exception {
        var verifier = new HmacPaymentProviderSignatureVerifier("TEST=" + SECRET_BASE64);
        String signature = sign("TEST", "event-1", "a".repeat(64));

        assertFalse(verifier.verify("TEST", "event-2", "a".repeat(64), signature));
        assertFalse(verifier.verify("OTHER", "event-1", "a".repeat(64), signature));
        assertFalse(verifier.verify("TEST", "event-1", "a".repeat(64), "not-base64"));
    }

    @Test
    void rejectsMissingConfigurationAndInvalidSecretConfiguration() {
        var verifier = new HmacPaymentProviderSignatureVerifier("");
        assertFalse(verifier.verify("TEST", "event-1", "a".repeat(64), "anything"));
        assertThrows(IllegalArgumentException.class,
                () -> new HmacPaymentProviderSignatureVerifier("TEST=too-short"));
    }

    private String sign(String providerCode, String eventId, String payloadDigest) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
        byte[] result = mac.doFinal((providerCode + "\n" + eventId + "\n" + payloadDigest)
                .getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(result);
    }
}
