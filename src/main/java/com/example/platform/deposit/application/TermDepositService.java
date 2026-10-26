package com.example.platform.deposit.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.deposit.domain.TermDepositException;
import com.example.platform.deposit.domain.TermDepositRecord;
import com.example.platform.deposit.domain.TermDepositStatus;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.deposit.persistence.TermDepositRepository;
import com.example.platform.balance.application.CustomerAccountBalanceService;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.api.WorkflowRequestResponse;
import com.example.platform.workflow.application.WorkflowService;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TermDepositService {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private final TermDepositRepository deposits;
    private final InterestRateRepository rates;
    private final CustomerAccountRepository accounts;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;
    private final LedgerJournalService ledger;
    private final CustomerAccountBalanceService balances;
    private final TermDepositLiabilityAccountService liabilityAccounts;
    private final TermDepositInterestExpenseAccountService interestExpenseAccounts;
    private final WorkflowService workflows;

    public TermDepositService(TermDepositRepository deposits, InterestRateRepository rates,
            CustomerAccountRepository accounts, PrivacyAuthorizationPolicy privacy, AuditEventService audit,
            LedgerJournalService ledger, CustomerAccountBalanceService balances,
            TermDepositLiabilityAccountService liabilityAccounts,
            TermDepositInterestExpenseAccountService interestExpenseAccounts,
            WorkflowService workflows) {
        this.deposits = deposits;
        this.rates = rates;
        this.accounts = accounts;
        this.privacy = privacy;
        this.audit = audit;
        this.ledger = ledger;
        this.balances = balances;
        this.liabilityAccounts = liabilityAccounts;
        this.interestExpenseAccounts = interestExpenseAccounts;
        this.workflows = workflows;
    }

    @Transactional
    public TermDepositRecord open(OpenTermDepositCommand command) {
        IdentityPrincipal actor = requireActor("deposits:create:own", "deposits:create:any");
        requirePrivacy();
        if (command == null || command.customerAccountId() == null || command.rateVersionId() == null
                || command.principalAmount() == null || command.principalAmount().signum() <= 0
                || command.termDays() < 1 || command.termDays() > 3650 || command.idempotencyKey() == null
                || !KEY.matcher(command.idempotencyKey()).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_REQUEST_INVALID", "error.deposit.request_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(command.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_ACCOUNT_NOT_FOUND", "error.deposit.account_not_found"));
        requireOwnerOrAny(actor, account, "deposits:create:any");
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_ACCOUNT_INACTIVE", "error.deposit.account_inactive");
        }
        InterestRateVersionRecord rate = rates.findById(command.rateVersionId()).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_RATE_NOT_FOUND", "error.deposit.rate_not_found"));
        LocalDate start = LocalDate.now(ZoneOffset.UTC);
        LocalDate maturity = start.plusDays(command.termDays());
        if (!account.productId().equals(rate.productId()) || !account.baseCurrency().equals(rate.currencyCode())
                || !"FIXED".equals(rate.rateType()) || rate.annualRate() == null
                || start.isBefore(rate.effectiveFrom())
                || (rate.effectiveTo() != null && !maturity.isBefore(rate.effectiveTo()))) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_RATE_INVALID", "error.deposit.rate_invalid");
        }
        String keyHash = sha256(command.idempotencyKey());
        String requestHash = sha256(command.customerAccountId() + "|" + command.rateVersionId() + "|"
                + command.principalAmount().stripTrailingZeros() + "|" + command.termDays());
        var existing = deposits.findByIdempotencyHash(keyHash);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(requestHash)) {
                throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_IDEMPOTENCY_CONFLICT", "error.deposit.idempotency_conflict");
            }
            return existing.get();
        }
        InstantPair timestamps = InstantPair.now();
        TermDepositRecord deposit = new TermDepositRecord(UUID.randomUUID(), account.accountId(), account.ownerIdentityUserId(),
                rate.rateVersionId(), command.principalAmount(), rate.annualRate(), rate.dayCountBasis(), account.baseCurrency(),
                command.termDays(), start, maturity, TermDepositStatus.DRAFT, keyHash, requestHash, actor.getUserId(),
                timestamps.created(), timestamps.updated());
        if (deposits.insert(deposit) != 1) {
            return deposits.findByIdempotencyHash(keyHash).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "TERM_DEPOSIT_IDEMPOTENCY_CONFLICT", "error.deposit.idempotency_conflict"));
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "TERM_DEPOSIT.DRAFT_CREATED", "TERM_DEPOSIT",
                deposit.depositId(), "TERM_DEPOSIT", deposit.depositId(), deposit.customerAccountId(), null,
                "DRAFT", AuditOutcome.SUCCESS, "TERM_DEPOSIT_DRAFT_CREATED",
                "TERM_DEPOSIT_DRAFT_CREATED"));
        return deposit;
    }

    @Transactional(readOnly = true)
    public TermDepositRecord get(UUID depositId) {
        IdentityPrincipal actor = requireActor("deposits:read:own", "deposits:read:any");
        requirePrivacy();
        TermDepositRecord deposit = deposits.findById(depositId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (!deposit.ownerIdentityUserId().equals(actor.getUserId()) && !has("deposits:read:any")) {
            throw new AccessDeniedException("The term deposit is not visible to this identity");
        }
        return deposit;
    }

    @Transactional
    public TermDepositRecord fund(UUID depositId, String idempotencyKey) {
        IdentityPrincipal actor = requireActor("deposits:create:own", "deposits:create:any");
        requirePrivacy();
        if (depositId == null || idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_FUNDING_INVALID", "error.deposit.funding_invalid");
        }
        TermDepositRecord deposit = deposits.findById(depositId, true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (!deposit.ownerIdentityUserId().equals(actor.getUserId()) && !has("deposits:create:any")) {
            throw new AccessDeniedException("The term deposit is not owned by this identity");
        }
        if (deposit.status() == TermDepositStatus.ACTIVE) {
            return deposit;
        }
        if (deposit.status() != TermDepositStatus.DRAFT) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_INVALID", "error.deposit.state_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(deposit.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_ACCOUNT_NOT_FOUND", "error.deposit.account_not_found"));
        UUID liabilityAccountId = liabilityAccounts.getOrCreate(deposit.currencyCode(), actor.getUserId());
        String ledgerKey = "TERM_DEPOSIT_FUNDING|" + deposit.depositId() + "|" + idempotencyKey;
        ledger.createAndPostInternal(new JournalDraft(deposit.currencyCode(), "CUSTOMER_ACCOUNT", account.accountId(),
                "TERM_DEPOSIT_FUNDING", java.util.List.of(
                        new JournalLineDraft(account.ledgerControlAccountId(), LedgerLineSide.DEBIT,
                                deposit.principalAmount(), "TERM_DEPOSIT_FUNDING"),
                        new JournalLineDraft(liabilityAccountId, LedgerLineSide.CREDIT,
                                deposit.principalAmount(), "TERM_DEPOSIT_FUNDING"))), ledgerKey, actor.getUserId(), true);
        balances.assertAvailableAfterPosting(account.accountId());
        if (deposits.markFunded(deposit.depositId()) != 1) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_CONCURRENT", "error.deposit.state_concurrent");
        }
        TermDepositRecord funded = deposits.findById(deposit.depositId(), false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        audit.record(AuditEventDraft.user(actor.getUserId(), "TERM_DEPOSIT.FUNDED", "TERM_DEPOSIT",
                funded.depositId(), "TERM_DEPOSIT", funded.depositId(), funded.customerAccountId(), "DRAFT", "ACTIVE",
                AuditOutcome.SUCCESS, "TERM_DEPOSIT_FUNDED", "TERM_DEPOSIT_FUNDED"));
        return funded;
    }

    @Transactional
    public TermDepositRecord mature(UUID depositId, String idempotencyKey) {
        IdentityPrincipal actor = requireActor("deposits:settle:own", "deposits:settle:any");
        requirePrivacy();
        if (depositId == null || idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_SETTLEMENT_INVALID", "error.deposit.settlement_invalid");
        }
        TermDepositRecord deposit = deposits.findById(depositId, true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (!deposit.ownerIdentityUserId().equals(actor.getUserId()) && !has("deposits:settle:any")) {
            throw new AccessDeniedException("The term deposit is not owned by this identity");
        }
        if (deposit.status() == TermDepositStatus.MATURED) {
            return deposit;
        }
        if (deposit.status() != TermDepositStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_INVALID", "error.deposit.state_invalid");
        }
        if (LocalDate.now(ZoneOffset.UTC).isBefore(deposit.maturityDate())) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_NOT_MATURE", "error.deposit.not_mature");
        }
        return settleMatured(deposit, actor.getUserId(), idempotencyKey);
    }

    @Transactional
    public int settleDueDeposits(UUID schedulerActorId, int batchSize) {
        if (schedulerActorId == null || batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("A valid scheduler actor and batch size are required");
        }
        int settled = 0;
        for (TermDepositRecord deposit : deposits.lockDueActive(batchSize)) {
            settleMatured(deposit, schedulerActorId,
                    "SCHEDULED:" + deposit.depositId() + ":" + deposit.maturityDate());
            settled++;
        }
        return settled;
    }

    private TermDepositRecord settleMatured(TermDepositRecord deposit, UUID actorId, String idempotencyKey) {
        CustomerAccountRecord account = accounts.findAccount(deposit.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_ACCOUNT_NOT_FOUND", "error.deposit.account_not_found"));
        BigDecimal interest = projectedInterest(deposit);
        BigDecimal settlementAmount = deposit.principalAmount().add(interest);
        UUID liabilityAccountId = liabilityAccounts.getOrCreate(deposit.currencyCode(), actorId);
        List<JournalLineDraft> lines = new ArrayList<>();
        lines.add(new JournalLineDraft(liabilityAccountId, LedgerLineSide.DEBIT, deposit.principalAmount(), "TERM_DEPOSIT_MATURITY"));
        if (interest.signum() > 0) {
            UUID expenseAccountId = interestExpenseAccounts.getOrCreate(deposit.currencyCode(), actorId);
            lines.add(new JournalLineDraft(expenseAccountId, LedgerLineSide.DEBIT, interest, "TERM_DEPOSIT_INTEREST"));
        }
        lines.add(new JournalLineDraft(account.ledgerControlAccountId(), LedgerLineSide.CREDIT,
                settlementAmount, "TERM_DEPOSIT_MATURITY"));
        String ledgerIdempotencyKey = "TERM_DEPOSIT_MATURITY:" + deposit.depositId() + ":" + sha256(idempotencyKey);
        ledger.createAndPostInternal(new JournalDraft(deposit.currencyCode(), "CUSTOMER_ACCOUNT", account.accountId(),
                "TERM_DEPOSIT_MATURITY", lines), ledgerIdempotencyKey,
                actorId, true);
        // Posting listeners link the customer subledger movement before checking reconciliation and available balance.
        if (deposits.markMatured(deposit.depositId()) != 1) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_CONCURRENT", "error.deposit.state_concurrent");
        }
        TermDepositRecord matured = deposits.findById(deposit.depositId(), false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        audit.record(AuditEventDraft.user(actorId, "TERM_DEPOSIT.MATURED", "TERM_DEPOSIT",
                matured.depositId(), "TERM_DEPOSIT", matured.depositId(), matured.customerAccountId(), "ACTIVE", "MATURED",
                AuditOutcome.SUCCESS, "TERM_DEPOSIT_MATURED", "TERM_DEPOSIT_MATURED"));
        return matured;
    }

    @Transactional
    public WorkflowRequestResponse requestEarlyClose(UUID depositId, String reasonCode) {
        IdentityPrincipal actor = requireActor("deposits:close:own");
        requirePrivacy();
        if (depositId == null || reasonCode == null || !reasonCode.matches("[A-Z][A-Z0-9_-]{0,63}")) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_EARLY_CLOSE_INVALID", "error.deposit.early_close_invalid");
        }
        TermDepositRecord deposit = deposits.findById(depositId, false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (deposit.status() != TermDepositStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_INVALID", "error.deposit.state_invalid");
        }
        if (!deposit.ownerIdentityUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The term deposit is not owned by this identity");
        }
        if (!LocalDate.now(ZoneOffset.UTC).isBefore(deposit.maturityDate())) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_ALREADY_MATURE", "error.deposit.already_mature");
        }
        return workflows.create(new CreateWorkflowRequest("TERM_DEPOSIT_EARLY_CLOSE", depositId,
                actor.getUserId(), reasonCode, 1440));
    }

    @Transactional
    public TermDepositRecord closeEarly(UUID depositId, UUID workflowRequestId, String idempotencyKey) {
        IdentityPrincipal actor = requireActor("deposits:close:approve", "deposits:close:any");
        requirePrivacy();
        if (depositId == null || workflowRequestId == null || idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_EARLY_CLOSE_INVALID", "error.deposit.early_close_invalid");
        }
        if (!workflows.isApprovedForResource(workflowRequestId, "TERM_DEPOSIT_EARLY_CLOSE", "TERM_DEPOSIT", depositId)) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_WORKFLOW_NOT_APPROVED", "error.deposit.workflow_not_approved");
        }
        TermDepositRecord deposit = deposits.findById(depositId, true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (deposit.status() == TermDepositStatus.CANCELLED) {
            return deposit;
        }
        if (deposit.status() != TermDepositStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_INVALID", "error.deposit.state_invalid");
        }
        if (!LocalDate.now(ZoneOffset.UTC).isBefore(deposit.maturityDate())) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_ALREADY_MATURE", "error.deposit.already_mature");
        }
        CustomerAccountRecord account = accounts.findAccount(deposit.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_ACCOUNT_NOT_FOUND", "error.deposit.account_not_found"));
        UUID liabilityAccountId = liabilityAccounts.getOrCreate(deposit.currencyCode(), actor.getUserId());
        // Early-close policy: all unearned interest is forfeited; principal is returned in full.
        ledger.createAndPostInternal(new JournalDraft(deposit.currencyCode(), "CUSTOMER_ACCOUNT", account.accountId(),
                "TERM_DEPOSIT_EARLY_CLOSE", List.of(
                        new JournalLineDraft(liabilityAccountId, LedgerLineSide.DEBIT,
                                deposit.principalAmount(), "TERM_DEPOSIT_EARLY_CLOSE"),
                        new JournalLineDraft(account.ledgerControlAccountId(), LedgerLineSide.CREDIT,
                                deposit.principalAmount(), "TERM_DEPOSIT_EARLY_CLOSE"))),
                "TERM_DEPOSIT_EARLY_CLOSE|" + deposit.depositId() + "|" + idempotencyKey, actor.getUserId(), true);
        balances.assertAvailableAfterPosting(account.accountId());
        if (deposits.markCancelled(deposit.depositId()) != 1) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_STATE_CONCURRENT", "error.deposit.state_concurrent");
        }
        TermDepositRecord cancelled = deposits.findById(deposit.depositId(), false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        audit.record(AuditEventDraft.user(actor.getUserId(), "TERM_DEPOSIT.EARLY_CLOSED", "TERM_DEPOSIT",
                cancelled.depositId(), "TERM_DEPOSIT", cancelled.depositId(), cancelled.customerAccountId(), "ACTIVE", "CANCELLED",
                AuditOutcome.SUCCESS, "TERM_DEPOSIT_EARLY_CLOSED_INTEREST_FORFEITED", "TERM_DEPOSIT_EARLY_CLOSED"));
        return cancelled;
    }

    public BigDecimal projectedInterest(TermDepositRecord deposit) {
        BigDecimal divisor = switch (deposit.dayCountBasis()) {
            case "ACTUAL_366" -> BigDecimal.valueOf(366);
            case "THIRTY_360" -> BigDecimal.valueOf(360);
            default -> BigDecimal.valueOf(365);
        };
        return deposit.principalAmount().multiply(deposit.annualRate())
                .multiply(BigDecimal.valueOf(deposit.termDays())).divide(divisor, 8, RoundingMode.HALF_UP);
    }

    private void requirePrivacy() {
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), "TERM_DEPOSIT")) {
            throw new AccessDeniedException("Term-deposit privacy permission is required");
        }
    }

    private IdentityPrincipal requireActor(String... authorities) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal actor)
                || java.util.Arrays.stream(authorities).noneMatch(this::has)) {
            throw new AccessDeniedException("The required term-deposit authority is missing");
        }
        return actor;
    }

    private void requireOwnerOrAny(IdentityPrincipal actor, CustomerAccountRecord account, String anyAuthority) {
        if (!account.ownerIdentityUserId().equals(actor.getUserId()) && !has(anyAuthority)) {
            throw new AccessDeniedException("The term deposit is not owned by this identity");
        }
    }

    private boolean has(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required", exception);
        }
    }

    private TermDepositException error(HttpStatus status, String code, String key) {
        return new TermDepositException(status, code, key);
    }

    private record InstantPair(java.time.Instant created, java.time.Instant updated) {
        static InstantPair now() { java.time.Instant now = java.time.Instant.now(); return new InstantPair(now, now); }
    }
}
