package com.example.platform.ledger.application;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.ledger.persistence.LedgerCurrencyPolicyRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerCurrencyPolicyService {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private final LedgerCurrencyPolicyRepository policies;
    private final AuditEventService auditEvents;
    private final boolean referenceEnforcement;

    public LedgerCurrencyPolicyService(LedgerCurrencyPolicyRepository policies, AuditEventService auditEvents,
            @Value("${app.financial.currency-reference-enforcement:false}") boolean referenceEnforcement) {
        this.policies = policies;
        this.auditEvents = auditEvents;
        this.referenceEnforcement = referenceEnforcement;
    }

    @Transactional
    public LedgerCurrencyPolicy configure(String currencyCode, int fractionDigits, RoundingMode roundingMode) {
        UUID actorId = LedgerAuthorization.require("ledger:currency:policy:manage");
        if (currencyCode == null || !CURRENCY.matcher(currencyCode).matches()
                || fractionDigits < 0 || fractionDigits > 8 || roundingMode == null
                || roundingMode == RoundingMode.UNNECESSARY) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_CURRENCY_POLICY_INVALID",
                    "error.ledger.currency_policy_invalid");
        }
        if (referenceEnforcement && !policies.hasApprovedReference(currencyCode, fractionDigits)) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_CURRENCY_REFERENCE_NOT_APPROVED",
                    "error.ledger.currency_reference_not_approved");
        }
        Instant now = Instant.now();
        LedgerCurrencyPolicy proposed = new LedgerCurrencyPolicy(currencyCode, fractionDigits, roundingMode,
                actorId, now);
        int inserted = policies.insert(proposed);
        LedgerCurrencyPolicy existing = policies.find(currencyCode).orElseThrow(() ->
                new LedgerException(HttpStatus.CONFLICT, "LEDGER_CURRENCY_POLICY_CONFLICT",
                        "error.ledger.currency_policy_conflict"));
        if (existing.fractionDigits() != fractionDigits || existing.roundingMode() != roundingMode) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_CURRENCY_POLICY_CONFLICT",
                    "error.ledger.currency_policy_conflict");
        }
        if (inserted == 1) {
            auditEvents.record(AuditEventDraft.user(actorId, "LEDGER.CURRENCY_POLICY_CONFIGURED", "LEDGER",
                    UUID.randomUUID(), "LEDGER_CURRENCY_POLICY", null, null, null, "CONFIGURED",
                    AuditOutcome.SUCCESS, "POLICY_CONFIGURED", "CURRENCY_POLICY_CONFIGURED"));
            return proposed;
        }
        return existing;
    }

    @Transactional(readOnly = true)
    public LedgerCurrencyPolicy requireConfigured(String currencyCode) {
        return policies.find(currencyCode).orElseThrow(() ->
                new LedgerException(HttpStatus.CONFLICT, "LEDGER_CURRENCY_POLICY_NOT_FOUND",
                        "error.ledger.currency_policy_not_found"));
    }
}
