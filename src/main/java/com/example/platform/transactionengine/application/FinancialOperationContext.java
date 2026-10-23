package com.example.platform.transactionengine.application;

import com.example.platform.balance.domain.CustomerAccountBalanceSnapshot;
import com.example.platform.transactionengine.domain.FinancialOperationRecord;

public record FinancialOperationContext(
        FinancialOperationRecord operation,
        CustomerAccountBalanceSnapshot balanceSnapshot) {
}
