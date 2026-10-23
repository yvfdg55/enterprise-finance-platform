package com.example.platform.kyc.storage;

public final class KycStoredDataCorruptException extends RuntimeException {

    public KycStoredDataCorruptException() {
        super("Stored KYC payload cannot be authenticated");
    }
}
