package com.example.platform.accounts.application;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountLedgerMappingRecord;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.LedgerAccountService;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerAccountLedgerMappingService {

    private final CustomerAccountRepository accounts;
    private final LedgerAccountService ledgerAccounts;
    private final LedgerCurrencyPolicyService currencies;
    private final AuditEventService auditEvents;

    public CustomerAccountLedgerMappingService(CustomerAccountRepository accounts,
            LedgerAccountService ledgerAccounts,
            LedgerCurrencyPolicyService currencies,
            AuditEventService auditEvents) {
        this.accounts = accounts;
        this.ledgerAccounts = ledgerAccounts;
        this.currencies = currencies;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public CustomerAccountLedgerMappingRecord configure(CustomerType accountType,
            String currencyCode, UUID ledgerControlAccountId) {
        UUID actorId = requireActor();
        if (accountType == null || currencyCode == null || !currencyCode.matches("[A-Z]{3}")
                || ledgerControlAccountId == null) {
            throw new CustomerAccountException(HttpStatus.BAD_REQUEST,
                    "CUSTOMER_ACCOUNT_MAPPING_INVALID", "error.accounts.mapping_invalid");
        }
        currencies.requireConfigured(currencyCode);
        ledgerAccounts.validateCustomerSubledgerControlAccount(ledgerControlAccountId);
        var existing = accounts.findMapping(accountType, currencyCode);
        if (existing.isPresent()) {
            if (existing.get().ledgerControlAccountId().equals(ledgerControlAccountId)) {
                return existing.get();
            }
            throw new CustomerAccountException(HttpStatus.CONFLICT,
                    "CUSTOMER_ACCOUNT_MAPPING_IMMUTABLE", "error.accounts.mapping_immutable");
        }
        if (accounts.hasExistingMappingForControlAccount(ledgerControlAccountId, currencyCode)) {
            throw new CustomerAccountException(HttpStatus.CONFLICT,
                    "CUSTOMER_ACCOUNT_MAPPING_CONFLICT", "error.accounts.mapping_conflict");
        }
        CustomerAccountLedgerMappingRecord mapping = new CustomerAccountLedgerMappingRecord(
                accountType, currencyCode, ledgerControlAccountId, actorId, Instant.now());
        try {
            if (accounts.insertMapping(mapping) != 1) {
                throw new CustomerAccountException(HttpStatus.CONFLICT,
                        "CUSTOMER_ACCOUNT_MAPPING_CONFLICT", "error.accounts.mapping_conflict");
            }
        } catch (DataIntegrityViolationException exception) {
            throw new CustomerAccountException(HttpStatus.CONFLICT,
                    "CUSTOMER_ACCOUNT_MAPPING_CONFLICT", "error.accounts.mapping_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT.LEDGER_MAPPING_CREATED", "ACCOUNTS",
                UUID.randomUUID(), "ACCOUNT_LEDGER_MAPPING", ledgerControlAccountId, null,
                null, "CONFIGURED", AuditOutcome.SUCCESS, "MAPPING_CONFIGURED", "LEDGER_MAPPING_CREATED"));
        return mapping;
    }

    private UUID requireActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || authentication.getAuthorities().stream().noneMatch(
                        authority -> "accounts:ledger-mappings:manage".equals(authority.getAuthority()))) {
            throw new AccessDeniedException("Account ledger-mapping management authority is required");
        }
        return principal.getUserId();
    }
}
