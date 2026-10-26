package com.example.platform.transfer.application;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InternalTransferClearingAccountService {
    private final LedgerAccountRepository accounts;
    public InternalTransferClearingAccountService(LedgerAccountRepository accounts) { this.accounts = accounts; }

    @Transactional
    public UUID getOrCreate(String currency, UUID actorId) {
        String code = "INTERNAL.TRANSFER." + currency;
        return accounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseGet(() -> {
            LedgerAccountRecord account = new LedgerAccountRecord(UUID.randomUUID(), code,
                    LedgerAccountType.ASSET, null, "Internal transfer clearing " + currency,
                    "حساب تسوية التحويل الداخلي " + currency, true, actorId, Instant.now());
            try {
                accounts.insert(account);
                return account.accountId();
            } catch (DataIntegrityViolationException race) {
                return accounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseThrow();
            }
        });
    }
}
