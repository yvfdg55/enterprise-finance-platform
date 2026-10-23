package com.example.platform.kyc.storage;

import java.nio.charset.StandardCharsets;

public class DocumentSignatureDetector {

    private static final byte[] PNG_SIGNATURE = new byte[] {
            (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10
    };

    public String detect(byte[] bytes) {
        if (bytes == null || bytes.length < 8) {
            return null;
        }
        if (startsWith(bytes, PNG_SIGNATURE) && contains(bytes, "IEND".getBytes(StandardCharsets.US_ASCII))) {
            return "image/png";
        }
        if (startsWith(bytes, new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff})
                && endsWith(bytes, new byte[] {(byte) 0xff, (byte) 0xd9})) {
            return "image/jpeg";
        }
        if (startsWith(bytes, "%PDF-".getBytes(StandardCharsets.US_ASCII))
                && new String(bytes, StandardCharsets.ISO_8859_1).stripTrailing().endsWith("%%EOF")) {
            return "application/pdf";
        }
        return null;
    }

    private boolean startsWith(byte[] bytes, byte[] signature) {
        if (bytes.length < signature.length) {
            return false;
        }
        for (int index = 0; index < signature.length; index++) {
            if (bytes[index] != signature[index]) {
                return false;
            }
        }
        return true;
    }

    private boolean endsWith(byte[] bytes, byte[] signature) {
        if (bytes.length < signature.length) {
            return false;
        }
        int offset = bytes.length - signature.length;
        for (int index = 0; index < signature.length; index++) {
            if (bytes[offset + index] != signature[index]) {
                return false;
            }
        }
        return true;
    }

    private boolean contains(byte[] bytes, byte[] token) {
        outer: for (int start = 0; start <= bytes.length - token.length; start++) {
            for (int offset = 0; offset < token.length; offset++) {
                if (bytes[start + offset] != token[offset]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
