package com.example.platform.kyc.storage;

public final class KycStorageUnavailableException extends RuntimeException {

    public KycStorageUnavailableException() {
        super("Private KYC storage is unavailable");
    }
}
