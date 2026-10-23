package com.example.platform.kyc.provider;

public interface IdentityVerificationProvider {

    IdentityVerificationResult verify(String documentTypeCode, String detectedMimeType, byte[] documentBytes);
}
