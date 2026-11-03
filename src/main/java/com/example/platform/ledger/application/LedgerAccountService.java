package com.example.platform.ledger.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.ledger.persistence.LedgerChartOfAccountsRepository;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerAccountService {

    private static final Pattern ACCOUNT_CODE = Pattern.compile("[A-Z0-9][A-Z0-9._-]{0,31}");
    private final LedgerAccountRepository accounts;
    private final LedgerChartOfAccountsRepository chartReleases;
    private final AuditEventService auditEvents;
    private final boolean chartEnforcement;

    public LedgerAccountService(LedgerAccountRepository accounts, LedgerChartOfAccountsRepository chartReleases,
            AuditEventService auditEvents,
            @Value("${app.financial.chart-of-accounts-enforcement:false}") boolean chartEnforcement) {
        this.accounts = accounts;
        this.chartReleases = chartReleases;
        this.auditEvents = auditEvents;
        this.chartEnforcement = chartEnforcement;
    }

    @Transactional
    public LedgerAccountRecord create(CreateLedgerAccount command) {
        UUID actorId = LedgerAuthorization.require("ledger:accounts:manage");
        validate(command);
        if (chartEnforcement && !chartReleases.hasApprovedRelease()) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_CHART_OF_ACCOUNTS_NOT_APPROVED",
                    "error.ledger.chart_of_accounts_not_approved");
        }
        if (command.parentAccountId() != null) {
            LedgerAccountRecord parent = accounts.findById(command.parentAccountId(), true).orElseThrow(() ->
                    new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_PARENT_INVALID",
                            "error.ledger.account_parent_invalid"));
            if (!parent.active() || parent.accountType() != command.accountType() || accounts.hasPostedEntries(parent.accountId())) {
                throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_PARENT_INVALID",
                        "error.ledger.account_parent_invalid");
            }
        }
        LedgerAccountRecord record = new LedgerAccountRecord(UUID.randomUUID(), command.accountCode(),
                command.accountType(), command.parentAccountId(), command.nameEn().trim(), command.nameAr().trim(),
                true, actorId, Instant.now());
        try {
            accounts.insert(record);
        } catch (DataIntegrityViolationException exception) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_CONFLICT",
                    "error.ledger.account_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "LEDGER.ACCOUNT_CREATED", "LEDGER",
                record.accountId(), "LEDGER_ACCOUNT", record.accountId(), record.parentAccountId(),
                null, "ACTIVE", AuditOutcome.SUCCESS, "ACCOUNT_CREATED", "ACCOUNT_CREATED"));
        return record;
    }

    @Transactional
    public LedgerAccountRecord deactivate(UUID accountId) {
        UUID actorId = LedgerAuthorization.require("ledger:accounts:manage");
        LedgerAccountRecord existing = accounts.findById(accountId, true).orElseThrow(() ->
                new LedgerException(HttpStatus.NOT_FOUND, "LEDGER_ACCOUNT_NOT_FOUND", "error.ledger.account_not_found"));
        if (!existing.active()) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_INACTIVE",
                    "error.ledger.account_inactive");
        }
        if (accounts.hasActiveChildren(accountId)) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_HAS_CHILDREN",
                    "error.ledger.account_has_children");
        }
        if (accounts.deactivate(accountId) != 1) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_INACTIVE",
                    "error.ledger.account_inactive");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "LEDGER.ACCOUNT_DEACTIVATED", "LEDGER",
                accountId, "LEDGER_ACCOUNT", accountId, existing.parentAccountId(), "ACTIVE", "INACTIVE",
                AuditOutcome.SUCCESS, "ACCOUNT_DEACTIVATED", "ACCOUNT_DEACTIVATED"));
        return new LedgerAccountRecord(existing.accountId(), existing.accountCode(), existing.accountType(),
                existing.parentAccountId(), existing.nameEn(), existing.nameAr(), false,
                existing.createdByUserId(), existing.createdAt());
    }

    @Transactional(readOnly = true)
    public List<LedgerAccountRecord> list() {
        LedgerAuthorization.require("ledger:accounts:read");
        return accounts.list();
    }

    @Transactional(readOnly = true)
    public LedgerAccountRecord validateCustomerSubledgerControlAccount(UUID accountId) {
        LedgerAuthorization.require("ledger:accounts:read");
        LedgerAccountRecord account = accounts.findById(accountId, false).orElseThrow(() ->
                new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_NOT_POSTABLE",
                        "error.ledger.account_not_postable"));
        if (!account.active() || account.accountType() != com.example.platform.ledger.domain.LedgerAccountType.LIABILITY
                || accounts.hasChildren(accountId) || accounts.hasJournalEntries(accountId)) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_NOT_POSTABLE",
                    "error.ledger.account_not_postable");
        }
        return account;
    }

    private void validate(CreateLedgerAccount command) {
        if (command == null || command.accountType() == null || command.accountCode() == null
                || !ACCOUNT_CODE.matcher(command.accountCode()).matches()
                || command.nameEn() == null || command.nameAr() == null
                || command.nameEn().isBlank() || command.nameAr().isBlank()
                || command.nameEn().trim().length() > 160 || command.nameAr().trim().length() > 160) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_ACCOUNT_INVALID",
                    "error.ledger.account_invalid");
        }
    }
}
