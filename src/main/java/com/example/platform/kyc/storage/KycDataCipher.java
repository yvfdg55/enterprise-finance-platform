package com.example.platform.kyc.storage;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class KycDataCipher {

    private static final byte[] MAGIC = "KYC1".getBytes(StandardCharsets.US_ASCII);
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private final String encodedKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public KycDataCipher(@Value("${kyc.storage.encryption-key-base64:}") String encodedKey) {
        this.encodedKey = encodedKey;
    }

    public byte[] encrypt(byte[] cleartext) {
        try {
            byte[] nonce = new byte[NONCE_LENGTH];
            secureRandom.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            cipher.updateAAD(MAGIC);
            byte[] ciphertext = cipher.doFinal(cleartext);
            return ByteBuffer.allocate(MAGIC.length + NONCE_LENGTH + ciphertext.length)
                    .put(MAGIC).put(nonce).put(ciphertext).array();
        } catch (GeneralSecurityException exception) {
            throw new KycStorageUnavailableException();
        }
    }

    public byte[] decrypt(byte[] encrypted) {
        if (encrypted == null || encrypted.length < MAGIC.length + NONCE_LENGTH + 16
                || !Arrays.equals(MAGIC, Arrays.copyOfRange(encrypted, 0, MAGIC.length))) {
            throw new KycStoredDataCorruptException();
        }
        try {
            byte[] nonce = Arrays.copyOfRange(encrypted, MAGIC.length, MAGIC.length + NONCE_LENGTH);
            byte[] ciphertext = Arrays.copyOfRange(encrypted, MAGIC.length + NONCE_LENGTH, encrypted.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            cipher.updateAAD(MAGIC);
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException exception) {
            throw new KycStoredDataCorruptException();
        }
    }

    private SecretKeySpec key() {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(encodedKey);
            if (keyBytes.length != 32) {
                throw new KycStorageUnavailableException();
            }
            return new SecretKeySpec(keyBytes, "AES");
        } catch (IllegalArgumentException exception) {
            throw new KycStorageUnavailableException();
        }
    }
}
