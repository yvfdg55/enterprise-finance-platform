package com.example.platform.identity.mfa.application;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MfaKeyRing {
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,48}");
    private final Map<String, SecretKey> keys;
    private final String activeKeyId;

    public MfaKeyRing(
            @Value("${identity.mfa.keyring:}") String serializedKeyring,
            @Value("${identity.mfa.active-key-id:}") String activeKeyId) {
        Map<String, SecretKey> parsed = new LinkedHashMap<>();
        String config = serializedKeyring == null ? "" : serializedKeyring.trim();
        String active = activeKeyId == null ? "" : activeKeyId.trim();
        if (config.isEmpty() && active.isEmpty()) {
            this.keys = Map.of();
            this.activeKeyId = "";
            return;
        }
        if (config.isEmpty() || active.isEmpty()) {
            throw new IllegalStateException("MFA encryption keyring configuration is incomplete");
        }
        try {
            for (String entry : config.split(";", -1)) {
                String[] parts = entry.split("=", 2);
                if (parts.length != 2 || !KEY_ID.matcher(parts[0]).matches()) {
                    throw new IllegalArgumentException();
                }
                byte[] rawKey = Base64.getDecoder().decode(parts[1]);
                if (rawKey.length != 32 || parsed.containsKey(parts[0])) {
                    throw new IllegalArgumentException();
                }
                parsed.put(parts[0], new SecretKeySpec(rawKey, "AES"));
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("MFA encryption keyring configuration is invalid");
        }
        if (!parsed.containsKey(active)) {
            throw new IllegalStateException("MFA active encryption key is absent from the configured keyring");
        }
        this.keys = Map.copyOf(parsed);
        this.activeKeyId = active;
    }

    public boolean isAvailable() {
        return !activeKeyId.isEmpty() && keys.containsKey(activeKeyId);
    }

    String activeKeyId() {
        if (!isAvailable()) {
            throw new MfaEncryptionUnavailableException();
        }
        return activeKeyId;
    }

    SecretKey activeKey() {
        return key(activeKeyId());
    }

    SecretKey key(String keyId) {
        SecretKey key = keys.get(keyId);
        if (key == null) {
            throw new MfaEncryptionUnavailableException();
        }
        return key;
    }
}
