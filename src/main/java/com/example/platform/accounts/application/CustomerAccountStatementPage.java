package com.example.platform.accounts.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.example.platform.accounts.domain.CustomerAccountStatementEntry;

public record CustomerAccountStatementPage(
        List<CustomerAccountStatementEntry> entries,
        long totalElements,
        int page,
        int size,
        LocalDate fromDate,
        LocalDate toDate,
        BigDecimal openingBalance,
        BigDecimal closingBalance) {
}
