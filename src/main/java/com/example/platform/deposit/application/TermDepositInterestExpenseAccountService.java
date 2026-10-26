package com.example.platform.deposit.application;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TermDepositInterestExpenseAccountService {
    private final LedgerAccountRepository accounts;

    public TermDepositInterestExpenseAccountService(LedgerAccountRepository accounts) { this.accounts = accounts; }

    @Transactional
    public UUID getOrCreate(String currencyCode, UUID actorId) {
        String code = "TERM.INTEREST.EXPENSE." + currencyCode;
        return accounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseGet(() -> {
            LedgerAccountRecord account = new LedgerAccountRecord(UUID.randomUUID(), code, LedgerAccountType.EXPENSE,
                    null, "Term deposit interest expense " + currencyCode, "مصروف فائدة الودائع لأجل " + currencyCode,
                    true, actorId, Instant.now());
            try {
                accounts.insert(account);
                return account.accountId();
            } catch (DataIntegrityViolationException race) {
                return accounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseThrow();
            }
        });
    }
}
