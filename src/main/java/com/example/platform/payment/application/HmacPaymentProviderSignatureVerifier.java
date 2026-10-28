package com.example.platform.payment.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Verifies provider callbacks using HMAC-SHA256 over the canonical UTF-8 message:
 * providerCode + "\\n" + providerEventId + "\\n" + payloadDigest.
 *
 * The signature is standard Base64 and the configured secret list is
 * PROVIDER_CODE=BASE64_SECRET;PROVIDER_CODE_2=BASE64_SECRET_2.
 */
@Component
@ConditionalOnProperty(name = "payment.callbacks.signature-mode", havingValue = "hmac")
public class HmacPaymentProviderSignatureVerifier implements PaymentProviderSignatureVerifier {
    private static final String ALGORITHM = "HmacSHA256";
    private final Map<String, byte[]> secrets;

    public HmacPaymentProviderSignatureVerifier(
            @Value("${payment.callbacks.hmac-secrets:}") String serializedSecrets) {
        this.secrets = parseSecrets(serializedSecrets);
    }

    @Override
    public boolean verify(String providerCode, String providerEventId, String payloadDigest, String signature) {
        if (providerCode == null || providerEventId == null || payloadDigest == null || signature == null) {
            return false;
        }
        byte[] secret = secrets.get(providerCode);
        if (secret == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            byte[] expected = mac.doFinal(canonicalMessage(providerCode, providerEventId, payloadDigest)
                    .getBytes(StandardCharsets.UTF_8));
            byte[] actual = Base64.getDecoder().decode(signature);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException | GeneralSecurityException exception) {
            return false;
        }
    }

    private static String canonicalMessage(String providerCode, String providerEventId, String payloadDigest) {
        return providerCode + "\n" + providerEventId + "\n" + payloadDigest;
    }

    private static Map<String, byte[]> parseSecrets(String serializedSecrets) {
        Map<String, byte[]> parsed = new HashMap<>();
        if (serializedSecrets == null || serializedSecrets.isBlank()) {
            return Map.of();
        }
        for (String entry : serializedSecrets.split(";")) {
            String[] parts = entry.split("=", 2);
            if (parts.length != 2 || !parts[0].matches("[A-Z][A-Z0-9_.-]{0,31}") || parts[1].isBlank()) {
                throw new IllegalArgumentException("Invalid payment callback HMAC secret configuration");
            }
            byte[] secret;
            try {
                secret = Base64.getDecoder().decode(parts[1]);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Payment callback HMAC secrets must be Base64", exception);
            }
            if (secret.length < 32) {
                throw new IllegalArgumentException("Payment callback HMAC secrets must contain at least 256 bits");
            }
            if (parsed.put(parts[0], secret) != null) {
                throw new IllegalArgumentException("Duplicate payment callback HMAC provider code");
            }
        }
        return Map.copyOf(parsed);
    }
}
