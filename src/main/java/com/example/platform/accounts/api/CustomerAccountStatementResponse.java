package com.example.platform.accounts.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.example.platform.accounts.application.CustomerAccountStatementPage;

public record CustomerAccountStatementResponse(
        List<CustomerAccountStatementEntryResponse> entries,
        long totalElements,
        int page,
        int size,
        boolean hasNext,
        LocalDate fromDate,
        LocalDate toDate,
        BigDecimal openingBalance,
        BigDecimal closingBalance) {

    public static CustomerAccountStatementResponse from(CustomerAccountStatementPage result) {
        List<CustomerAccountStatementEntryResponse> entries = result.entries().stream()
                .map(CustomerAccountStatementEntryResponse::from)
                .toList();
        long consumed = (long) result.page() * result.size() + entries.size();
        return new CustomerAccountStatementResponse(entries, result.totalElements(), result.page(), result.size(),
                consumed < result.totalElements(), result.fromDate(), result.toDate(), result.openingBalance(),
                result.closingBalance());
    }
}
