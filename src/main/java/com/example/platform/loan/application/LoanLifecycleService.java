package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import com.example.platform.ledger.domain.LedgerEntryRecord;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import com.example.platform.ledger.persistence.LedgerCurrencyPolicyRepository;
import com.example.platform.loan.api.LoanLifecycleApiModels.ContractResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.OfferResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.PayoffQuoteResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.RepaymentResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.ScheduleLine;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanLifecycleRecords;
import com.example.platform.loan.domain.LoanLifecycleRecords.Contract;
import com.example.platform.loan.domain.LoanLifecycleRecords.Installment;
import com.example.platform.loan.domain.LoanLifecycleRecords.Offer;
import com.example.platform.loan.domain.LoanLifecycleRecords.Product;
import com.example.platform.loan.domain.LoanLifecycleRecords.Repayment;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.loan.persistence.LoanLifecycleRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoanLifecycleService {
    private static final MathContext CALC = new MathContext(28, RoundingMode.HALF_EVEN);
    private final LoanLifecycleRepository lifecycle;
    private final LoanApplicationRepository applications;
    private final CustomerAccountRepository customerAccounts;
    private final LedgerAccountRepository ledgerAccounts;
    private final LedgerCurrencyPolicyRepository currencies;
    private final LedgerJournalService journals;
    private final WorkflowService workflows;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;
    private final boolean simulationEnabled;

    public LoanLifecycleService(LoanLifecycleRepository lifecycle, LoanApplicationRepository applications,
            CustomerAccountRepository customerAccounts, LedgerAccountRepository ledgerAccounts,
            LedgerCurrencyPolicyRepository currencies, LedgerJournalService journals,
            WorkflowService workflows,
            PrivacyAuthorizationPolicy privacy, AuditEventService audit,
            @Value("${loans.simulation.enabled:false}") boolean simulationEnabled) {
        this.lifecycle = lifecycle;
        this.applications = applications;
        this.customerAccounts = customerAccounts;
        this.ledgerAccounts = ledgerAccounts;
        this.currencies = currencies;
        this.journals = journals;
        this.workflows = workflows;
        this.privacy = privacy;
        this.audit = audit;
        this.simulationEnabled = simulationEnabled;
    }

    @Transactional
    public OfferResponse createOffer(UUID applicationId, String productCode, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireAuthority("loans:offer:create");
        requireAuthority("workflow:requests:create:any");
        requirePrivacy("LOAN_APPLICATION");
        validateKey(rawKey);
        if (applicationId == null || productCode == null || !productCode.matches("[A-Z][A-Z0-9_-]{0,47}")) {
            throw bad(HttpStatus.BAD_REQUEST, "LOAN_OFFER_INVALID");
        }
        LoanApplicationRecord application = applications.findById(applicationId)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND"));
        if (!workflows.isApprovedForResource(application.workflowRequestId(), "LOAN_APPLICATION_REVIEW",
                "LOAN_APPLICATION", applicationId)) {
            throw bad(HttpStatus.CONFLICT, "LOAN_APPLICATION_NOT_APPROVED");
        }
        String keyHash = sha256(rawKey);
        String requestHash = sha256(applicationId + "|" + productCode);
        lifecycle.lockKey("LOAN_OFFER", keyHash);
        var replay = lifecycle.findOfferByKeyHash(keyHash);
        if (replay.isPresent()) {
            Offer previous = replay.get();
            if (!previous.requestHash().equals(requestHash)) {
                throw bad(HttpStatus.CONFLICT, "LOAN_OFFER_IDEMPOTENCY_CONFLICT");
            }
            ensureOfferReadable(previous);
            return offerResponse(previous);
        }
        Product product = lifecycle.findActiveProduct(productCode)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_DEMO_PRODUCT_NOT_FOUND"));
        LedgerCurrencyPolicy currency = currencies.find(application.currencyCode())
                .orElseThrow(() -> bad(HttpStatus.CONFLICT, "LOAN_CURRENCY_NOT_CONFIGURED"));
        if (!product.currencyCode().equals(application.currencyCode())
                || application.requestedAmount().compareTo(product.minimumPrincipal()) < 0
                || application.requestedAmount().compareTo(product.maximumPrincipal()) > 0
                || application.requestedTermMonths() < product.minimumTermMonths()
                || application.requestedTermMonths() > product.maximumTermMonths()) {
            throw bad(HttpStatus.CONFLICT, "LOAN_REQUEST_OUTSIDE_DEMO_PRODUCT_LIMITS");
        }
        BigDecimal principal = exactMoney(application.requestedAmount(), currency);
        BigDecimal fee = principal.multiply(product.originationFeeRate(), CALC)
                .setScale(currency.fractionDigits(), currency.roundingMode());
        if (fee.compareTo(principal) >= 0) {
            throw bad(HttpStatus.CONFLICT, "LOAN_DEMO_FEE_INVALID");
        }
        ScheduleCalculation calc = amortization(principal, product.annualRate(),
                application.requestedTermMonths(), currency, LocalDate.now(ZoneOffset.UTC));
        UUID offerId = UUID.randomUUID();
        var approval = workflows.create(new CreateWorkflowRequest("LOAN_OFFER_APPROVAL", offerId,
                application.ownerIdentityUserId(), "LOAN_OFFER_APPROVAL_REQUIRED", 10080));
        Instant now = Instant.now();
        Offer offer = new Offer(offerId, applicationId, application.ownerIdentityUserId(), product.productCode(),
                product.version(), approval.requestId(), product.currencyCode(), principal, product.annualRate(),
                fee, principal.subtract(fee), application.requestedTermMonths(), calc.monthlyPayment(),
                calc.totalInterest(), principal.add(calc.totalInterest()), now.plusSeconds(14L * 86400L),
                keyHash, requestHash, actor.getUserId(), now, calc.schedule());
        lifecycle.insertOffer(offer);
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.OFFER_CREATED", "LOANS", offerId,
                "LOAN_OFFER", offerId, applicationId, null, "PENDING_APPROVAL", AuditOutcome.SUCCESS,
                "DEMO_OFFER_CREATED", "NON_PRODUCTION_OFFER_CREATED"));
        return offerResponse(offer);
    }

    @Transactional(readOnly = true)
    public OfferResponse getOffer(UUID offerId) {
        requirePrivacy("LOAN_OFFER");
        Offer offer = lifecycle.findOffer(offerId)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_OFFER_NOT_FOUND"));
        ensureOfferReadable(offer);
        return offerResponse(offer);
    }

    @Transactional
    public ContractResponse acceptOffer(UUID offerId, UUID accountId, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireAuthority("loans:contract:accept:own");
        requirePrivacy("LOAN_CONTRACT");
        validateKey(rawKey);
        if (offerId == null || accountId == null) {
            throw bad(HttpStatus.BAD_REQUEST, "LOAN_ACCEPTANCE_INVALID");
        }
        Offer offer = lifecycle.findOffer(offerId)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_OFFER_NOT_FOUND"));
        if (!offer.ownerUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("Only the loan applicant may accept this offer");
        }
        String keyHash = sha256(rawKey);
        String requestHash = sha256("ACCEPT|" + offerId + "|" + accountId);
        lifecycle.lockKey("LOAN_ACCEPT", keyHash);
        var keyReplay = lifecycle.findContractByAcceptanceHash(keyHash);
        if (keyReplay.isPresent()) {
            Contract previous = keyReplay.get();
            if (!previous.acceptanceRequestHash().equals(requestHash)) {
                throw bad(HttpStatus.CONFLICT, "LOAN_ACCEPTANCE_IDEMPOTENCY_CONFLICT");
            }
            return contractResponse(previous);
        }
        var existing = lifecycle.findContractByOffer(offerId, true);
        if (existing.isPresent()) {
            if (!existing.get().customerAccountId().equals(accountId)) {
                throw bad(HttpStatus.CONFLICT, "LOAN_OFFER_ALREADY_ACCEPTED");
            }
            return contractResponse(existing.get());
        }
        if (offer.validUntil().isBefore(Instant.now())) {
            throw bad(HttpStatus.CONFLICT, "LOAN_OFFER_EXPIRED");
        }
        if (!workflows.isApprovedForResource(offer.approvalWorkflowId(), "LOAN_OFFER_APPROVAL",
                "LOAN_OFFER", offerId)) {
            throw bad(HttpStatus.CONFLICT, "LOAN_OFFER_NOT_APPROVED");
        }
        CustomerAccountRecord account = customerAccounts.findAccount(accountId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CUSTOMER_ACCOUNT_NOT_FOUND"));
        if (!account.ownerIdentityUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The destination account is not owned by the applicant");
        }
        if (account.status() != CustomerAccountStatus.ACTIVE || !account.baseCurrency().equals(offer.currencyCode())) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CUSTOMER_ACCOUNT_NOT_ELIGIBLE");
        }
        LedgerCurrencyPolicy currency = currencies.find(offer.currencyCode())
                .orElseThrow(() -> bad(HttpStatus.CONFLICT, "LOAN_CURRENCY_NOT_CONFIGURED"));
        Instant now = Instant.now();
        Contract contract = new Contract(UUID.randomUUID(), offer.offerId(), offer.applicationId(),
                offer.ownerUserId(), accountId, offer.currencyCode(), offer.principal(), offer.principal(),
                offer.annualRate(), offer.feeAmount(), offer.monthlyPayment(), offer.termMonths(), "SIGNED",
                null, keyHash, requestHash, actor.getUserId(), now, null);
        lifecycle.insertContract(contract);
        List<com.example.platform.loan.domain.LoanLifecycleRecords.ScheduleLine> schedule =
                redate(offer.schedule(), LocalDate.now(ZoneOffset.UTC));
        lifecycle.insertInstallments(contract.contractId(), schedule);
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.CONTRACT_ACCEPTED", "LOANS",
                contract.contractId(), "LOAN_CONTRACT", contract.contractId(), offerId,
                "OFFERED", "SIGNED", AuditOutcome.SUCCESS, "OFFER_ACCEPTED", "DEMO_CONTRACT_SIGNED"));
        return contractResponse(contract);
    }

    @Transactional
    public ContractResponse disburse(UUID contractId) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireAuthority("loans:simulate:disburse");
        requirePrivacy("LOAN_CONTRACT");
        Contract contract = lifecycle.findContract(contractId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        if (contract.status().equals("ACTIVE") || contract.status().equals("PAID")) {
            return contractResponse(contract);
        }
        if (!contract.status().equals("SIGNED")) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_NOT_DISBURSABLE");
        }
        CustomerAccountRecord account = customerAccounts.findAccount(contract.customerAccountId(), true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CUSTOMER_ACCOUNT_NOT_FOUND"));
        if (account.status() != CustomerAccountStatus.ACTIVE || !account.ownerIdentityUserId().equals(contract.ownerUserId())
                || !account.baseCurrency().equals(contract.currencyCode())) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CUSTOMER_ACCOUNT_NOT_ELIGIBLE");
        }
        UUID receivable = getOrCreateLedgerAccount("DEMO.LOAN.RECEIVABLE." + contract.currencyCode(),
                LedgerAccountType.ASSET, "Demo loan receivables " + contract.currencyCode(),
                "ذمم قروض تجريبية " + contract.currencyCode(), actor.getUserId());
        List<JournalLineDraft> lines = new ArrayList<>();
        lines.add(new JournalLineDraft(receivable, LedgerLineSide.DEBIT, contract.principal(), "LOAN_DISBURSEMENT"));
        lines.add(new JournalLineDraft(account.ledgerControlAccountId(), LedgerLineSide.CREDIT,
                contract.principal().subtract(contract.feeAmount()), "LOAN_DISBURSEMENT"));
        if (contract.feeAmount().signum() > 0) {
            UUID feeIncome = getOrCreateLedgerAccount("DEMO.LOAN.FEE.INCOME." + contract.currencyCode(),
                    LedgerAccountType.REVENUE, "Demo loan fee income " + contract.currencyCode(),
                    "إيراد رسوم قروض تجريبية " + contract.currencyCode(), actor.getUserId());
            lines.add(new JournalLineDraft(feeIncome, LedgerLineSide.CREDIT, contract.feeAmount(), "LOAN_ORIGINATION_FEE"));
        }
        LedgerEntryRecord entry = journals.createAndPostInternal(new JournalDraft(contract.currencyCode(),
                "CUSTOMER_ACCOUNT", account.accountId(), "LOAN_DISBURSEMENT", lines),
                "LOAN_DISBURSEMENT:" + contract.contractId(), actor.getUserId());
        // Ordered BEFORE_COMMIT listeners link the account subledger then verify available balance and reconciliation.
        Instant now = Instant.now();
        if (lifecycle.markDisbursed(contract.contractId(), entry.entryId(), now) != 1) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_DISBURSEMENT_RACE");
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.DISBURSED", "LOANS",
                contract.contractId(), "LOAN_CONTRACT", contract.contractId(), entry.entryId(),
                "SIGNED", "ACTIVE", AuditOutcome.SUCCESS, "DEMO_DISBURSEMENT", "NON_PRODUCTION_LEDGER_POSTED"));
        return lifecycle.findContract(contract.contractId(), false).map(this::contractResponse).orElseThrow();
    }

    @Transactional
    public RepaymentResponse repay(UUID contractId, BigDecimal requestedAmount, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireRepaymentAuthority(actor);
        requirePrivacy("LOAN_REPAYMENT");
        validateKey(rawKey);
        if (requestedAmount == null || requestedAmount.signum() <= 0) {
            throw bad(HttpStatus.BAD_REQUEST, "LOAN_REPAYMENT_AMOUNT_INVALID");
        }
        Contract contract = lifecycle.findContract(contractId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        authorizeContractRead(contract, actor);
        LedgerCurrencyPolicy currency = currencies.find(contract.currencyCode())
                .orElseThrow(() -> bad(HttpStatus.CONFLICT, "LOAN_CURRENCY_NOT_CONFIGURED"));
        BigDecimal amount = exactMoney(requestedAmount, currency);
        String keyHash = sha256(rawKey);
        String requestHash = sha256("REPAY|" + contractId + "|" + amount.toPlainString());
        lifecycle.lockKey("LOAN_REPAYMENT", keyHash);
        var replay = lifecycle.findRepaymentByKeyHash(keyHash);
        if (replay.isPresent()) {
            Repayment old = replay.get();
            if (!old.requestHash().equals(requestHash) || !old.contractId().equals(contractId)
                    || !old.createdByUserId().equals(actor.getUserId())) {
                throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_IDEMPOTENCY_CONFLICT");
            }
            return repaymentResponse(old);
        }
        if (!contract.status().equals("ACTIVE")) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_NOT_ACTIVE");
        }
        List<Installment> due = lifecycle.findDueInstallments(contractId, LocalDate.now(ZoneOffset.UTC), true);
        if (due.isEmpty()) {
            throw bad(HttpStatus.CONFLICT, "LOAN_NO_INSTALLMENT_DUE");
        }
        BigDecimal maxDue = due.stream().map(row -> row.principalDue().subtract(row.principalPaid())
                .add(row.interestDue().subtract(row.interestPaid()))).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(maxDue) > 0) {
            throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_EXCEEDS_CURRENT_DUE");
        }
        RepaymentAllocation allocation = allocateDue(due, amount, LocalDate.now(ZoneOffset.UTC));
        return postRepayment(contract, amount, allocation.principal(), allocation.interest(), false,
                keyHash, requestHash, actor, allocation.updatedRows(), allocation.snapshots());
    }

    @Transactional(readOnly = true)
    public PayoffQuoteResponse quotePayoff(UUID contractId) {
        requirePrivacy("LOAN_CONTRACT");
        Contract contract = lifecycle.findContract(contractId, false)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        authorizeContractRead(contract, actor());
        if (!contract.status().equals("ACTIVE")) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_NOT_ACTIVE");
        }
        BigDecimal dueInterest = unpaidDueInterest(contractId, LocalDate.now(ZoneOffset.UTC));
        return new PayoffQuoteResponse(contractId, contract.currencyCode(), contract.outstandingPrincipal(),
                dueInterest, contract.outstandingPrincipal().add(dueInterest), LocalDate.now(ZoneOffset.UTC), true);
    }

    @Transactional
    public RepaymentResponse earlyPayoff(UUID contractId, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireRepaymentAuthority(actor);
        requirePrivacy("LOAN_REPAYMENT");
        validateKey(rawKey);
        Contract contract = lifecycle.findContract(contractId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        authorizeContractRead(contract, actor);
        String keyHash = sha256(rawKey);
        String requestHash = sha256("EARLY_PAYOFF|" + contractId);
        lifecycle.lockKey("LOAN_REPAYMENT", keyHash);
        var replay = lifecycle.findRepaymentByKeyHash(keyHash);
        if (replay.isPresent()) {
            Repayment old = replay.get();
            if (!old.requestHash().equals(requestHash) || !old.contractId().equals(contractId)
                    || !old.createdByUserId().equals(actor.getUserId())) {
                throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_IDEMPOTENCY_CONFLICT");
            }
            return repaymentResponse(old);
        }
        if (!contract.status().equals("ACTIVE")) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_NOT_ACTIVE");
        }
        List<Installment> all = lifecycle.findAllInstallments(contractId, true);
        List<Installment> due = all.stream().filter(row -> !row.dueDate().isAfter(LocalDate.now(ZoneOffset.UTC))
                && !row.status().equals("PAID") && !row.status().equals("CANCELLED")).toList();
        BigDecimal dueInterest = due.stream().map(row -> row.interestDue().subtract(row.interestPaid()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        LedgerCurrencyPolicy currency = currencies.find(contract.currencyCode())
                .orElseThrow(() -> bad(HttpStatus.CONFLICT, "LOAN_CURRENCY_NOT_CONFIGURED"));
        BigDecimal amount = exactMoney(contract.outstandingPrincipal().add(dueInterest), currency);
        RepaymentAllocation allocation = allocatePayoff(all, amount, contract.outstandingPrincipal(), dueInterest,
                LocalDate.now(ZoneOffset.UTC));
        return postRepayment(contract, amount, allocation.principal(), allocation.interest(), true,
                keyHash, requestHash, actor, allocation.updatedRows(), allocation.snapshots());
    }

    @Transactional
    public RepaymentResponse reverseRepayment(UUID contractId, UUID repaymentId, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireAuthority("loans:simulate:reverse");
        requireAuthority("ledger:entries:reverse");
        requirePrivacy("LOAN_REPAYMENT");
        validateKey(rawKey);
        Contract contract = lifecycle.findContract(contractId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        Repayment repayment = lifecycle.findRepayment(repaymentId)
                .filter(row -> row.contractId().equals(contractId))
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_REPAYMENT_NOT_FOUND"));
        String keyHash = sha256(rawKey);
        String requestHash = sha256("REVERSE_REPAYMENT|" + contractId + "|" + repaymentId);
        lifecycle.lockKey("LOAN_REPAYMENT_REVERSAL", keyHash);
        var replay = lifecycle.findReversalByKeyHash(keyHash);
        if (replay.isPresent()) {
            if (!replay.get().requestHash().equals(requestHash)) {
                throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_REVERSAL_IDEMPOTENCY_CONFLICT");
            }
            return repaymentResponse(repayment);
        }
        if (lifecycle.findReversalByRepayment(repaymentId).isPresent()
                || !lifecycle.isLatestRepayment(contractId, repaymentId)) {
            throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_NOT_REVERSIBLE");
        }
        var snapshots = lifecycle.findInstallmentSnapshots(repaymentId);
        if (snapshots.isEmpty()) {
            throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_SNAPSHOT_MISSING");
        }
        LedgerEntryRecord reversalEntry = journals.reversePostedEntry(repayment.ledgerEntryId(),
                "LOAN_REPAYMENT_CORRECTION", "LOAN_REPAYMENT_REVERSAL:" + keyHash);
        for (var snapshot : snapshots) {
            if (lifecycle.restoreInstallment(snapshot) != 1) {
                throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_RESTORE_CONFLICT");
            }
        }
        BigDecimal restoredOutstanding = contract.outstandingPrincipal().add(repayment.principalAmount());
        if (lifecycle.restoreContractAfterReversal(contractId, restoredOutstanding) != 1) {
            throw bad(HttpStatus.CONFLICT, "LOAN_REPAYMENT_RESTORE_CONFLICT");
        }
        Instant now = Instant.now();
        lifecycle.insertReversal(new LoanLifecycleRepository.Reversal(UUID.randomUUID(), repaymentId,
                contractId, reversalEntry.entryId(), keyHash, requestHash, actor.getUserId(), now));
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.REPAYMENT_REVERSED", "LOANS",
                repaymentId, "LOAN_REPAYMENT", repaymentId, reversalEntry.entryId(),
                "POSTED", "REVERSED", AuditOutcome.SUCCESS, "LOAN_REPAYMENT_CORRECTION",
                "LEDGER_AND_INSTALLMENTS_RESTORED"));
        return repaymentResponse(repayment);
    }

    @Transactional
    public ContractResponse reverseDisbursement(UUID contractId, String rawKey) {
        IdentityPrincipal actor = actor();
        requireSimulation();
        requireAuthority("loans:simulate:reverse");
        requireAuthority("ledger:entries:reverse");
        requirePrivacy("LOAN_CONTRACT");
        validateKey(rawKey);
        Contract contract = lifecycle.findContract(contractId, true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        String keyHash = sha256(rawKey);
        String requestHash = sha256("REVERSE_DISBURSEMENT|" + contractId);
        lifecycle.lockKey("LOAN_DISBURSEMENT_REVERSAL", keyHash);
        var replay = lifecycle.findDisbursementReversalByKeyHash(keyHash);
        if (replay.isPresent()) {
            if (!replay.get().requestHash().equals(requestHash)) {
                throw bad(HttpStatus.CONFLICT, "LOAN_DISBURSEMENT_REVERSAL_IDEMPOTENCY_CONFLICT");
            }
            return lifecycle.findContract(contractId, false).map(this::contractResponse).orElseThrow();
        }
        if (!contract.status().equals("ACTIVE") || contract.disbursementLedgerEntryId() == null
                || contract.outstandingPrincipal().compareTo(contract.principal()) != 0
                || lifecycle.hasUnreversedRepayment(contractId)) {
            throw bad(HttpStatus.CONFLICT, "LOAN_DISBURSEMENT_NOT_REVERSIBLE");
        }
        LedgerEntryRecord reversalEntry = journals.reversePostedEntry(contract.disbursementLedgerEntryId(),
                "LOAN_DISBURSEMENT_CORRECTION", "LOAN_DISBURSEMENT_REVERSAL:" + keyHash);
        if (lifecycle.markDisbursementReversed(contractId) != 1) {
            throw bad(HttpStatus.CONFLICT, "LOAN_DISBURSEMENT_REVERSAL_CONFLICT");
        }
        lifecycle.cancelUnpaidInstallments(contractId);
        Instant now = Instant.now();
        lifecycle.insertDisbursementReversal(new LoanLifecycleRepository.DisbursementReversal(
                UUID.randomUUID(), contractId, contract.disbursementLedgerEntryId(), reversalEntry.entryId(),
                keyHash, requestHash, actor.getUserId(), now));
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.DISBURSEMENT_REVERSED", "LOANS",
                contractId, "LOAN_CONTRACT", contractId, reversalEntry.entryId(), "ACTIVE", "CANCELLED",
                AuditOutcome.SUCCESS, "LOAN_DISBURSEMENT_CORRECTION", "LEDGER_POSTED_AND_CONTRACT_CANCELLED"));
        return lifecycle.findContract(contractId, false).map(this::contractResponse).orElseThrow();
    }

    @Transactional(readOnly = true)
    public ContractResponse getContract(UUID contractId) {
        requirePrivacy("LOAN_CONTRACT");
        Contract contract = lifecycle.findContract(contractId, false)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CONTRACT_NOT_FOUND"));
        authorizeContractRead(contract, actor());
        return contractResponse(contract);
    }

    private RepaymentResponse postRepayment(Contract contract, BigDecimal total, BigDecimal principal,
            BigDecimal interest, boolean earlyPayoff, String keyHash, String requestHash,
            IdentityPrincipal actor, List<Installment> updatedRows, List<Installment> snapshots) {
        CustomerAccountRecord account = customerAccounts.findAccount(contract.customerAccountId(), true)
                .orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "LOAN_CUSTOMER_ACCOUNT_NOT_FOUND"));
        if (account.status() != CustomerAccountStatus.ACTIVE || !account.baseCurrency().equals(contract.currencyCode())) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CUSTOMER_ACCOUNT_NOT_ELIGIBLE");
        }
        UUID receivable = getOrCreateLedgerAccount("DEMO.LOAN.RECEIVABLE." + contract.currencyCode(),
                LedgerAccountType.ASSET, "Demo loan receivables " + contract.currencyCode(),
                "ذمم قروض تجريبية " + contract.currencyCode(), actor.getUserId());
        UUID interestIncome = getOrCreateLedgerAccount("DEMO.LOAN.INTEREST.INCOME." + contract.currencyCode(),
                LedgerAccountType.REVENUE, "Demo loan interest income " + contract.currencyCode(),
                "إيرادات فوائد قروض تجريبية " + contract.currencyCode(), actor.getUserId());
        List<JournalLineDraft> lines = new ArrayList<>();
        lines.add(new JournalLineDraft(account.ledgerControlAccountId(), LedgerLineSide.DEBIT,
                total, "LOAN_REPAYMENT"));
        if (principal.signum() > 0) {
            lines.add(new JournalLineDraft(receivable, LedgerLineSide.CREDIT, principal, "LOAN_PRINCIPAL_REPAYMENT"));
        }
        if (interest.signum() > 0) {
            lines.add(new JournalLineDraft(interestIncome, LedgerLineSide.CREDIT, interest, "LOAN_INTEREST_REPAYMENT"));
        }
        LedgerEntryRecord entry = journals.createAndPostInternal(new JournalDraft(contract.currencyCode(),
                "CUSTOMER_ACCOUNT", account.accountId(), "LOAN_REPAYMENT", lines),
                "LOAN_REPAYMENT:" + keyHash, actor.getUserId());
        // Ordered BEFORE_COMMIT account listeners enforce the balance floor after the GL movement is linked.
        UUID repaymentId = UUID.randomUUID();
        Instant now = Instant.now();
        Repayment repayment = new Repayment(repaymentId, contract.contractId(), account.accountId(), total,
                principal, interest, earlyPayoff, entry.entryId(), keyHash, requestHash, actor.getUserId(), now);
        lifecycle.insertRepayment(repayment);
        lifecycle.insertInstallmentSnapshots(repaymentId, snapshots);
        for (Installment row : updatedRows) {
            if (lifecycle.updateInstallment(row) != 1) {
                throw bad(HttpStatus.CONFLICT, "LOAN_INSTALLMENT_UPDATE_CONFLICT");
            }
        }
        if (earlyPayoff) {
            lifecycle.cancelUnpaidInstallments(contract.contractId());
        }
        BigDecimal outstanding = contract.outstandingPrincipal().subtract(principal);
        boolean paid = outstanding.signum() == 0;
        if (lifecycle.updateContractAfterRepayment(contract.contractId(), outstanding, paid) != 1) {
            throw bad(HttpStatus.CONFLICT, "LOAN_CONTRACT_UPDATE_CONFLICT");
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), earlyPayoff ? "LOAN.EARLY_PAYOFF_POSTED" : "LOAN.REPAYMENT_POSTED",
                "LOANS", repaymentId, "LOAN_REPAYMENT", repaymentId, entry.entryId(),
                "DUE", paid ? "PAID" : "ACTIVE", AuditOutcome.SUCCESS,
                earlyPayoff ? "EARLY_PAYOFF" : "SCHEDULED_REPAYMENT", "SIMULATED_LEDGER_POSTED"));
        return repaymentResponse(repayment);
    }

    private RepaymentAllocation allocateDue(List<Installment> due, BigDecimal amount, LocalDate asOf) {
        BigDecimal remaining = amount;
        BigDecimal interest = BigDecimal.ZERO;
        BigDecimal principal = BigDecimal.ZERO;
        List<Installment> snapshots = List.copyOf(due);
        List<Installment> changed = new ArrayList<>();
        List<BigDecimal[]> paid = new ArrayList<>();
        for (Installment row : due) paid.add(new BigDecimal[]{row.principalPaid(), row.interestPaid()});
        for (int i = 0; i < due.size() && remaining.signum() > 0; i++) {
            Installment row = due.get(i);
            BigDecimal outstandingInterest = row.interestDue().subtract(paid.get(i)[1]);
            BigDecimal applied = remaining.min(outstandingInterest);
            paid.get(i)[1] = paid.get(i)[1].add(applied);
            remaining = remaining.subtract(applied);
            interest = interest.add(applied);
        }
        for (int i = 0; i < due.size() && remaining.signum() > 0; i++) {
            Installment row = due.get(i);
            BigDecimal outstandingPrincipal = row.principalDue().subtract(paid.get(i)[0]);
            BigDecimal applied = remaining.min(outstandingPrincipal);
            paid.get(i)[0] = paid.get(i)[0].add(applied);
            remaining = remaining.subtract(applied);
            principal = principal.add(applied);
        }
        for (int i = 0; i < due.size(); i++) {
            Installment row = due.get(i);
            boolean complete = paid.get(i)[0].compareTo(row.principalDue()) == 0
                    && paid.get(i)[1].compareTo(row.interestDue()) == 0;
            String status = complete ? "PAID" : row.dueDate().isBefore(asOf) ? "OVERDUE" : "PARTIAL";
            changed.add(new Installment(row.installmentId(), row.contractId(), row.installmentNo(), row.dueDate(),
                    row.principalDue(), row.interestDue(), paid.get(i)[0], paid.get(i)[1], status));
        }
        return new RepaymentAllocation(principal, interest, changed, snapshots);
    }

    private RepaymentAllocation allocatePayoff(List<Installment> all, BigDecimal amount,
            BigDecimal outstandingPrincipal, BigDecimal dueInterest, LocalDate asOf) {
        List<Installment> snapshots = List.copyOf(all);
        List<Installment> changed = new ArrayList<>();
        BigDecimal interestRemaining = dueInterest;
        BigDecimal principalRemaining = outstandingPrincipal;
        for (Installment row : all) {
            BigDecimal interestPaid = row.interestPaid();
            if (!row.dueDate().isAfter(asOf) && !row.status().equals("PAID")) {
                BigDecimal available = row.interestDue().subtract(interestPaid);
                BigDecimal allocation = interestRemaining.min(available);
                interestPaid = interestPaid.add(allocation);
                interestRemaining = interestRemaining.subtract(allocation);
            }
            BigDecimal principalPaid = row.principalPaid();
            BigDecimal availablePrincipal = row.principalDue().subtract(principalPaid);
            BigDecimal allocationPrincipal = principalRemaining.min(availablePrincipal);
            principalPaid = principalPaid.add(allocationPrincipal);
            principalRemaining = principalRemaining.subtract(allocationPrincipal);
            boolean principalDone = principalPaid.compareTo(row.principalDue()) == 0;
            boolean interestDone = row.dueDate().isAfter(asOf) || interestPaid.compareTo(row.interestDue()) == 0;
            String status = row.dueDate().isAfter(asOf) ? "CANCELLED"
                    : principalDone && interestDone ? "PAID" : row.status();
            changed.add(new Installment(row.installmentId(), row.contractId(), row.installmentNo(), row.dueDate(),
                    row.principalDue(), row.interestDue(), principalPaid, interestPaid, status));
        }
        if (principalRemaining.signum() != 0 || interestRemaining.signum() != 0
                || amount.compareTo(outstandingPrincipal.add(dueInterest)) != 0) {
            throw bad(HttpStatus.CONFLICT, "LOAN_PAYOFF_CALCULATION_INVALID");
        }
        return new RepaymentAllocation(outstandingPrincipal, dueInterest, changed, snapshots);
    }

    private BigDecimal unpaidDueInterest(UUID contractId, LocalDate asOf) {
        return lifecycle.findDueInstallments(contractId, asOf, false).stream()
                .map(row -> row.interestDue().subtract(row.interestPaid())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private ScheduleCalculation amortization(BigDecimal principal, BigDecimal annualRate, int months,
            LedgerCurrencyPolicy currency, LocalDate startDate) {
        int digits = currency.fractionDigits();
        BigDecimal monthlyRate = annualRate.divide(BigDecimal.valueOf(12), CALC);
        BigDecimal payment;
        if (monthlyRate.signum() == 0) {
            payment = principal.divide(BigDecimal.valueOf(months), digits, currency.roundingMode());
        } else {
            BigDecimal onePlus = BigDecimal.ONE.add(monthlyRate, CALC);
            BigDecimal denominator = BigDecimal.ONE.subtract(BigDecimal.ONE.divide(onePlus.pow(months, CALC), CALC), CALC);
            payment = principal.multiply(monthlyRate, CALC).divide(denominator, CALC)
                    .setScale(digits, currency.roundingMode());
        }
        BigDecimal balance = principal;
        BigDecimal totalInterest = BigDecimal.ZERO.setScale(digits);
        List<LoanLifecycleRecords.ScheduleLine> lines = new ArrayList<>();
        for (int installment = 1; installment <= months; installment++) {
            BigDecimal interest = balance.multiply(monthlyRate, CALC).setScale(digits, currency.roundingMode());
            BigDecimal installmentPrincipal = installment == months
                    ? balance : payment.subtract(interest).min(balance).setScale(digits, currency.roundingMode());
            if (installmentPrincipal.signum() <= 0) {
                throw bad(HttpStatus.CONFLICT, "LOAN_AMORTIZATION_INVALID");
            }
            balance = balance.subtract(installmentPrincipal).setScale(digits, currency.roundingMode());
            totalInterest = totalInterest.add(interest);
            lines.add(new LoanLifecycleRecords.ScheduleLine(installment,
                    startDate.plusMonths(installment), installmentPrincipal, interest));
        }
        if (balance.signum() != 0) {
            throw bad(HttpStatus.CONFLICT, "LOAN_AMORTIZATION_NOT_BALANCED");
        }
        return new ScheduleCalculation(payment, totalInterest, lines);
    }

    private List<LoanLifecycleRecords.ScheduleLine> redate(List<LoanLifecycleRecords.ScheduleLine> schedule,
            LocalDate startDate) {
        return schedule.stream().map(line -> new LoanLifecycleRecords.ScheduleLine(line.installmentNo(),
                startDate.plusMonths(line.installmentNo()), line.principalDue(), line.interestDue())).toList();
    }

    private OfferResponse offerResponse(Offer offer) {
        String status = lifecycle.findContractByOffer(offer.offerId(), false).isPresent()
                ? "ACCEPTED" : lifecycle.workflowStatus(offer.approvalWorkflowId());
        return new OfferResponse(offer.offerId(), offer.applicationId(), offer.ownerUserId(),
                offer.approvalWorkflowId(), status, offer.productCode(), offer.productVersion(), offer.currencyCode(),
                offer.principal(), offer.annualRate(), offer.feeAmount(), offer.netDisbursement(), offer.termMonths(),
                offer.monthlyPayment(), offer.totalInterest(), offer.totalRepayment(), offer.validUntil(), true,
                offer.schedule().stream().map(line -> new ScheduleLine(line.installmentNo(), line.dueDate(),
                        line.principalDue(), line.interestDue(), BigDecimal.ZERO, BigDecimal.ZERO, "OFFERED")).toList());
    }

    private ContractResponse contractResponse(Contract contract) {
        List<ScheduleLine> schedule = lifecycle.findAllInstallments(contract.contractId(), false).stream()
                .map(row -> new ScheduleLine(row.installmentNo(), row.dueDate(), row.principalDue(), row.interestDue(),
                        row.principalPaid(), row.interestPaid(), displayStatus(row))).toList();
        return new ContractResponse(contract.contractId(), contract.offerId(), contract.applicationId(),
                contract.customerAccountId(), contract.currencyCode(), contract.principal(),
                contract.outstandingPrincipal(), contract.annualRate(), contract.monthlyPayment(), contract.termMonths(),
                contract.status(), contract.disbursementLedgerEntryId(), contract.acceptedAt(), contract.disbursedAt(),
                true, schedule);
    }

    private String displayStatus(Installment row) {
        return (row.status().equals("PENDING") || row.status().equals("PARTIAL"))
                && row.dueDate().isBefore(LocalDate.now(ZoneOffset.UTC)) ? "OVERDUE" : row.status();
    }

    private RepaymentResponse repaymentResponse(Repayment repayment) {
        return new RepaymentResponse(repayment.repaymentId(), repayment.contractId(), repayment.amount(),
                repayment.principalAmount(), repayment.interestAmount(), repayment.earlyPayoff(),
                repayment.ledgerEntryId(), repayment.createdAt(), true);
    }

    private UUID getOrCreateLedgerAccount(String code, LedgerAccountType type,
            String nameEn, String nameAr, UUID actorId) {
        return ledgerAccounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseGet(() -> {
            LedgerAccountRecord account = new LedgerAccountRecord(UUID.randomUUID(), code, type, null,
                    nameEn, nameAr, true, actorId, Instant.now());
            try {
                ledgerAccounts.insert(account);
                return account.accountId();
            } catch (DataIntegrityViolationException race) {
                return ledgerAccounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseThrow();
            }
        });
    }

    private BigDecimal exactMoney(BigDecimal amount, LedgerCurrencyPolicy currency) {
        try {
            BigDecimal exact = amount.setScale(currency.fractionDigits(), RoundingMode.UNNECESSARY);
            if (exact.signum() <= 0 || exact.precision() > 19) {
                throw bad(HttpStatus.BAD_REQUEST, "LOAN_AMOUNT_INVALID");
            }
            return exact;
        } catch (ArithmeticException ex) {
            throw bad(HttpStatus.BAD_REQUEST, "LOAN_AMOUNT_SCALE_INVALID");
        }
    }

    private void ensureOfferReadable(Offer offer) {
        IdentityPrincipal current = actor();
        if (!offer.ownerUserId().equals(current.getUserId()) && !hasAuthority("loans:read:any")) {
            throw new AccessDeniedException("The loan offer is not visible to this identity");
        }
    }

    private void authorizeContractRead(Contract contract, IdentityPrincipal current) {
        if (!contract.ownerUserId().equals(current.getUserId())
                && !hasAuthority("loans:read:any") && !hasAuthority("loans:simulate:read:any")) {
            throw new AccessDeniedException("The loan contract is not visible to this identity");
        }
    }

    private void requireRepaymentAuthority(IdentityPrincipal actor) {
        boolean owner = hasAuthority("loans:simulate:repay:own");
        if (!owner && !hasAuthority("loans:simulate:repay:any")) {
            throw new AccessDeniedException("A repayment simulation permission is required");
        }
    }

    private void requirePrivacy(String category) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !privacy.mayAccess(authentication, category)) {
            throw new AccessDeniedException("The loan data classification does not allow this access");
        }
    }
    private void requireSimulation() {
        if (!simulationEnabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "LOAN_SIMULATION_DISABLED");
        }
    }
    private IdentityPrincipal actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required");
        }
        return principal;
    }
    private boolean hasAuthority(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }
    private void requireAuthority(String authority) {
        if (!hasAuthority(authority)) throw new AccessDeniedException("The required loan authority is missing");
    }
    private void validateKey(String rawKey) {
        if (rawKey == null || !rawKey.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw bad(HttpStatus.BAD_REQUEST, "LOAN_IDEMPOTENCY_KEY_INVALID");
        }
    }
    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
    private ResponseStatusException bad(HttpStatus status, String code) {
        return new ResponseStatusException(status, code);
    }
    private record ScheduleCalculation(BigDecimal monthlyPayment, BigDecimal totalInterest,
            List<LoanLifecycleRecords.ScheduleLine> schedule) { }
    private record RepaymentAllocation(BigDecimal principal, BigDecimal interest,
            List<Installment> updatedRows, List<Installment> snapshots) { }
}
