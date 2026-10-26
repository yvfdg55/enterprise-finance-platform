package com.example.platform.payment.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Verifies provider callbacks signed with HMAC-SHA256 over a stable canonical event string. */
public final class ConfiguredPaymentProviderSignatureVerifier implements PaymentProviderSignatureVerifier {
    private static final Pattern PROVIDER_CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern HEX_SIGNATURE = Pattern.compile("[0-9a-f]{64}");
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private final Map<String, byte[]> secrets;

    /**
     * @param providerSecrets semicolon-separated PROVIDER=Base64Secret entries. Each decoded secret must
     *                        contain at least 32 bytes.
     */
    public ConfiguredPaymentProviderSignatureVerifier(String providerSecrets) {
        this.secrets = parseSecrets(providerSecrets);
    }

    @Override
    public boolean verify(String providerCode, String providerEventId, String payloadDigest, String signature) {
        if (providerCode == null || providerEventId == null || payloadDigest == null || signature == null
                || !HEX_SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        byte[] secret = secrets.get(providerCode);
        if (secret == null) {
            return false;
        }
        String canonical = providerCode + "\n" + providerEventId + "\n" + payloadDigest;
        byte[] expected = hmac(secret, canonical.getBytes(StandardCharsets.UTF_8));
        byte[] supplied;
        try {
            supplied = HEX_SIGNATURE.matcher(signature).matches()
                    ? java.util.HexFormat.of().parseHex(signature) : new byte[0];
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return MessageDigest.isEqual(expected, supplied);
    }

    private Map<String, byte[]> parseSecrets(String configuration) {
        if (configuration == null || configuration.isBlank()) {
            throw new IllegalArgumentException("At least one provider callback HMAC secret is required");
        }
        Map<String, byte[]> parsed = new HashMap<>();
        for (String item : configuration.split(";", -1)) {
            String entry = item.trim();
            int separator = entry.indexOf('=');
            if (separator <= 0 || separator == entry.length() - 1) {
                throw new IllegalArgumentException("Invalid payment callback HMAC secret entry");
            }
            String providerCode = entry.substring(0, separator);
            String encodedSecret = entry.substring(separator + 1);
            if (!PROVIDER_CODE.matcher(providerCode).matches()) {
                throw new IllegalArgumentException("Invalid payment callback HMAC secret entry");
            }
            byte[] secret;
            try {
                secret = Base64.getDecoder().decode(encodedSecret);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Payment callback HMAC secret must be valid Base64", exception);
            }
            if (secret.length < 32) {
                throw new IllegalArgumentException("Payment callback HMAC secrets must contain at least 32 bytes");
            }
            if (parsed.putIfAbsent(providerCode, secret) != null) {
                throw new IllegalArgumentException("Duplicate payment callback provider code");
            }
        }
        return Map.copyOf(parsed);
    }

    private byte[] hmac(byte[] secret, byte[] message) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(message);
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }
}
