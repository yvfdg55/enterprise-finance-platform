package com.example.platform.transactionengine.domain;

/** Controlled origin channel for a banking operation. Branch identity is introduced separately. */
public enum BankingChannel {
    BRANCH,
    ATM,
    MOBILE,
    INTERNET,
    POS,
    CALL_CENTER,
    INTERNAL
}
