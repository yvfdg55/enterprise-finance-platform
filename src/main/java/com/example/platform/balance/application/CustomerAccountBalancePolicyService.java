package com.example.platform.balance.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.balance.domain.CustomerAccountBalancePolicy;
import com.example.platform.balance.persistence.CustomerAccountBalanceRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.application.WorkflowService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerAccountBalancePolicyService {

    private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private final CustomerAccountBalanceRepository balances;
    private final CustomerAccountRepository accounts;
    private final LedgerAccountPostingQueryService ledger;
    private final WorkflowService workflows;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService auditEvents;

    public CustomerAccountBalancePolicyService(CustomerAccountBalanceRepository balances,
            CustomerAccountRepository accounts, LedgerAccountPostingQueryService ledger,
            WorkflowService workflows, PrivacyAuthorizationPolicy privacy, AuditEventService auditEvents) {
        this.balances = balances;
        this.accounts = accounts;
        this.ledger = ledger;
        this.workflows = workflows;
        this.privacy = privacy;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public CustomerAccountBalancePolicy configure(UUID accountId, boolean negativeBalanceAllowed,
            BigDecimal overdraftLimit, UUID workflowRequestId, String reasonCode) {
        UUID actorId = requireActor();
        if (overdraftLimit == null || overdraftLimit.signum() < 0 || reasonCode == null
                || !REASON.matcher(reasonCode).matches() || workflowRequestId == null) {
            throw badRequest("BALANCE_POLICY_INVALID", "error.balance.policy_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(accountId, true).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
        if (account.status() == CustomerAccountStatus.CLOSED) {
            throw conflict("BALANCE_POLICY_ACCOUNT_CLOSED", "error.balance.account_closed");
        }
        if (!workflows.isApprovedForResource(workflowRequestId,
                "ACCOUNT_BALANCE_POLICY_CHANGE", "CUSTOMER_ACCOUNT", accountId)) {
            throw conflict("BALANCE_POLICY_APPROVAL_REQUIRED", "error.balance.approval_required");
        }
        int fractionDigits = balances.currencyFractionDigits(account.baseCurrency());
        BigDecimal normalizedLimit = exactAmount(overdraftLimit, fractionDigits);
        if (!negativeBalanceAllowed && normalizedLimit.signum() != 0) {
            throw badRequest("BALANCE_POLICY_INVALID", "error.balance.policy_invalid");
        }
        CustomerAccountBalancePolicy current = balances.findPolicyForUpdate(accountId).orElseThrow(() ->
                conflict("BALANCE_POLICY_MISSING", "error.balance.policy_missing"));
        if (current.workflowRequestId() != null && current.workflowRequestId().equals(workflowRequestId)) {
            if (current.negativeBalanceAllowed() != negativeBalanceAllowed
                    || current.overdraftLimit().compareTo(normalizedLimit) != 0) {
                throw conflict("BALANCE_IDEMPOTENCY_CONFLICT", "error.balance.idempotency_conflict");
            }
            return current;
        }
        BigDecimal book = ledger.customerAccountSubledgerBalance(accountId, account.baseCurrency());
        BigDecimal subledgerTotal = ledger.customerSubledgersTotal(account.ledgerControlAccountId(), account.baseCurrency());
        BigDecimal generalLedger = ledger.generalLedgerBalance(account.ledgerControlAccountId(), account.baseCurrency());
        if (subledgerTotal.compareTo(generalLedger) != 0) {
            throw conflict("CUSTOMER_ACCOUNT_RECONCILIATION_FAILED", "error.accounts.reconciliation_failed");
        }
        BigDecimal activeHolds = balances.sumActiveReservations(accountId, account.baseCurrency(), Instant.now());
        if (book.add(normalizedLimit).subtract(activeHolds).signum() < 0) {
            throw conflict("BALANCE_POLICY_WOULD_BREACH_AVAILABLE", "error.balance.policy_would_breach_available");
        }
        CustomerAccountBalancePolicy next = new CustomerAccountBalancePolicy(UUID.randomUUID(), accountId,
                current.version() + 1, negativeBalanceAllowed, normalizedLimit, workflowRequestId,
                actorId, Instant.now());
        balances.insertPolicy(next);
        if (balances.advancePolicyHead(accountId, current.policyId(), next.policyId()) != 1) {
            throw conflict("BALANCE_POLICY_CONCURRENT_CHANGE", "error.balance.policy_concurrent_change");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "BALANCE.POLICY_CHANGED", "BALANCE",
                workflowRequestId, "CUSTOMER_ACCOUNT", accountId, workflowRequestId,
                "VERSION_" + current.version(), "VERSION_" + next.version(), AuditOutcome.SUCCESS,
                reasonCode, "BALANCE_POLICY_CHANGED"));
        return next;
    }

    private UUID requireActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || authentication.getAuthorities().stream().noneMatch(a ->
                        "accounts:balance-policy:manage".equals(a.getAuthority()))) {
            throw new AccessDeniedException("An authorized balance-policy manager is required");
        }
        if (!privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT")
                || !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT_BALANCE")) {
            throw new AccessDeniedException("The account data classification does not allow this operation");
        }
        return principal.getUserId();
    }

    static BigDecimal exactAmount(BigDecimal amount, int fractionDigits) {
        try {
            BigDecimal exact = amount.setScale(fractionDigits, RoundingMode.UNNECESSARY);
            if (exact.signum() < 0 || exact.precision() > 30) {
                throw new ArithmeticException("out of range");
            }
            return exact;
        } catch (ArithmeticException exception) {
            throw badRequest("BALANCE_POLICY_INVALID", "error.balance.policy_invalid");
        }
    }

    private static CustomerAccountException badRequest(String code, String key) {
        return new CustomerAccountException(HttpStatus.BAD_REQUEST, code, key);
    }

    private static CustomerAccountException conflict(String code, String key) {
        return new CustomerAccountException(HttpStatus.CONFLICT, code, key);
    }

    private static CustomerAccountException notFound(String code, String key) {
        return new CustomerAccountException(HttpStatus.NOT_FOUND, code, key);
    }
}
