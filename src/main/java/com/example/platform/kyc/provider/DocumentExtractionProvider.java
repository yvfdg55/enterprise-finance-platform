package com.example.platform.kyc.provider;

public interface DocumentExtractionProvider {

    DocumentExtractionResult extract(String documentTypeCode, String detectedMimeType, byte[] documentBytes);
}
