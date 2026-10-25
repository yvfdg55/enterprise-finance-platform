package com.example.platform.accounts.application;

import java.util.List;

import com.example.platform.accounts.domain.CustomerAccountStatementEntry;

public record CustomerAccountStatementPage(
        List<CustomerAccountStatementEntry> entries,
        long totalElements,
        int page,
        int size) {
}
