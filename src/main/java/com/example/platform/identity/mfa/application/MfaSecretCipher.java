package com.example.platform.identity.mfa.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

import org.springframework.stereotype.Component;

@Component
public class MfaSecretCipher {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final MfaKeyRing keyRing;

    public MfaSecretCipher(MfaKeyRing keyRing) {
        this.keyRing = keyRing;
    }

    public String encrypt(UUID userId, String plaintext) {
        String keyId = keyRing.activeKeyId();
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keyRing.activeKey(), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(associatedData(userId, keyId));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            return "v1." + keyId + "." + encoder.encodeToString(nonce) + "." + encoder.encodeToString(ciphertext);
        } catch (GeneralSecurityException exception) {
            throw new MfaEncryptionUnavailableException();
        }
    }

    public String decrypt(UUID userId, String envelope) {
        try {
            String[] parts = envelope.split("\\.", -1);
            if (parts.length != 4 || !"v1".equals(parts[0])) {
                throw new IllegalArgumentException();
            }
            Base64.Decoder decoder = Base64.getUrlDecoder();
            byte[] nonce = decoder.decode(parts[2]);
            byte[] ciphertext = decoder.decode(parts[3]);
            if (nonce.length != NONCE_BYTES) {
                throw new IllegalArgumentException();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keyRing.key(parts[1]), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(associatedData(userId, parts[1]));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException | MfaEncryptionUnavailableException exception) {
            throw new MfaEncryptionUnavailableException();
        }
    }

    private byte[] associatedData(UUID userId, String keyId) {
        return ("enterprise-platform:mfa:totp:v1:" + userId + ":" + keyId).getBytes(StandardCharsets.UTF_8);
    }
}
