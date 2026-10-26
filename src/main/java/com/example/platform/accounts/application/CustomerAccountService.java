package com.example.platform.accounts.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountLedgerMappingRecord;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.CustomerAccountProductSnapshot;
import com.example.platform.accounts.product.persistence.AccountProductRepository;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.branch.domain.BankBranchStatus;
import com.example.platform.branch.persistence.BankBranchRepository;
import com.example.platform.customer.application.CustomerAccountHolderEligibility;
import com.example.platform.customer.application.CustomerAccountEligibilityQuery;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.fee.persistence.FeeRepository;
import com.example.platform.kyc.application.KycAccountEligibilityQuery;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.application.WorkflowService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerAccountService {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private final CustomerAccountRepository accounts;
    private final BankBranchRepository bankBranches;
    private final AccountProductRepository productCatalog;
    private final CustomerAccountBalanceHoldQuery balanceHolds;
    private final CustomerAccountEligibilityQuery customerEligibility;
    private final KycAccountEligibilityQuery kycEligibility;
    private final WorkflowService workflows;
    private final PrivacyAuthorizationPolicy privacy;
    private final LedgerAccountPostingQueryService ledger;
    private final AuditEventService auditEvents;
    private final InterestRateRepository interestRates;
    private final FeeRepository feeCatalog;

    public CustomerAccountService(
            CustomerAccountRepository accounts,
            BankBranchRepository bankBranches,
            AccountProductRepository productCatalog,
            CustomerAccountBalanceHoldQuery balanceHolds,
            CustomerAccountEligibilityQuery customerEligibility,
            KycAccountEligibilityQuery kycEligibility,
            WorkflowService workflows,
            PrivacyAuthorizationPolicy privacy,
            LedgerAccountPostingQueryService ledger,
            AuditEventService auditEvents, InterestRateRepository interestRates, FeeRepository feeCatalog) {
        this.accounts = accounts;
        this.bankBranches = bankBranches;
        this.productCatalog = productCatalog;
        this.balanceHolds = balanceHolds;
        this.customerEligibility = customerEligibility;
        this.kycEligibility = kycEligibility;
        this.workflows = workflows;
        this.privacy = privacy;
        this.ledger = ledger;
        this.auditEvents = auditEvents;
        this.interestRates = interestRates;
        this.feeCatalog = feeCatalog;
    }

    @Transactional
    public CustomerAccountRecord open(UUID customerProfileId, UUID productId, String currencyCode,
            UUID approvedWorkflowRequestId, String reasonCode) {
        return open(customerProfileId, productId, currencyCode, approvedWorkflowRequestId, reasonCode, null);
    }

    @Transactional
    public CustomerAccountRecord open(UUID customerProfileId, UUID productId, String currencyCode,
            UUID approvedWorkflowRequestId, String reasonCode, UUID openingBranchId) {
        UUID actorId = requireActor("accounts:open", false);
        validateReason(reasonCode);
        if (customerProfileId == null || productId == null || approvedWorkflowRequestId == null || currencyCode == null
                || !CURRENCY.matcher(currencyCode).matches()) {
            throw badRequest("CUSTOMER_ACCOUNT_REQUEST_INVALID", "error.accounts.request_invalid");
        }
        if (openingBranchId != null) {
            var openingBranch = bankBranches.find(openingBranchId, true);
            if (openingBranch.isEmpty() || openingBranch.get().status() != BankBranchStatus.ACTIVE) {
                throw conflict("CUSTOMER_ACCOUNT_BRANCH_INVALID", "error.accounts.branch_invalid");
            }
        }
        AccountProductRecord product = productCatalog.find(productId, true).orElseThrow(() ->
                notFound("ACCOUNT_PRODUCT_NOT_FOUND", "error.accounts.product_not_found"));
        if (product.status() != AccountProductStatus.ACTIVE) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_NOT_ACTIVE", "error.accounts.product_not_active");
        }
        if (!product.supportedCurrencies().contains(currencyCode)) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_CURRENCY_MISMATCH",
                    "error.accounts.product_currency_mismatch");
        }
        CustomerAccountHolderEligibility holder = customerEligibility.findHolder(customerProfileId)
                .orElseThrow(() -> notFound("CUSTOMER_ACCOUNT_CUSTOMER_NOT_FOUND", "error.accounts.customer_not_found"));
        if (holder.identityStatus() != IdentityUserStatus.ACTIVE) {
            throw conflict("CUSTOMER_ACCOUNT_IDENTITY_INACTIVE", "error.accounts.identity_inactive");
        }
        if (!product.eligibleCustomerTypes().isEmpty()
                && !product.eligibleCustomerTypes().contains(holder.customerType())) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_CUSTOMER_TYPE_MISMATCH",
                    "error.accounts.product_customer_type_mismatch");
        }
        if (!workflows.isApprovedForResource(approvedWorkflowRequestId,
                "ACCOUNT_OPEN", "CUSTOMER_PROFILE", customerProfileId)) {
            throw conflict("CUSTOMER_ACCOUNT_APPROVAL_REQUIRED", "error.accounts.approval_required");
        }
        CustomerAccountLedgerMappingRecord mapping = accounts.findMapping(holder.customerType(), currencyCode)
                .orElseThrow(() -> conflict("CUSTOMER_ACCOUNT_LEDGER_MAPPING_MISSING",
                        "error.accounts.ledger_mapping_missing"));
        UUID accountId = UUID.randomUUID();
        Instant now = Instant.now();
        CustomerAccountRecord record = new CustomerAccountRecord(accountId, accounts.nextAccountNumber(),
                customerProfileId, holder.identityUserId(), holder.customerType(), productId,
                openingBranchId, openingBranchId, currencyCode, mapping.ledgerControlAccountId(),
                CustomerAccountStatus.PENDING_ACTIVATION,
                approvedWorkflowRequestId, approvedWorkflowRequestId, actorId, now, now);
        try {
            accounts.insertAccount(record);
            accounts.insertProductSnapshot(snapshot(accountId, product, currencyCode, holder.customerType(), actorId, now));
            accounts.insertProductChannelLimitSnapshots(accountId, productId, actorId, now);
            captureInterestRateSnapshot(accountId, productId, currencyCode, actorId, now);
            feeCatalog.snapshotAccount(accountId, productId, actorId, now);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("CUSTOMER_ACCOUNT_OPEN_CONFLICT", "error.accounts.open_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT.ACCOUNT_OPENED_PENDING", "ACCOUNTS",
                approvedWorkflowRequestId, "CUSTOMER_ACCOUNT", accountId, approvedWorkflowRequestId,
                null, CustomerAccountStatus.PENDING_ACTIVATION.name(), AuditOutcome.SUCCESS,
                reasonCode, "ACCOUNT_OPENED_PENDING"));
        return record;
    }

    @Transactional
    public CustomerAccountRecord changeCurrentBranch(UUID accountId, UUID currentBranchId, String reasonCode) {
        UUID actorId = requireActor("accounts:branch:change", false);
        validateReason(reasonCode);
        CustomerAccountRecord current = requireAccount(accountId, true);
        if (current.status() == CustomerAccountStatus.CLOSED || current.currentBranchId() == null
                || currentBranchId == null
                || !bankBranches.find(currentBranchId, false)
                        .map(branch -> branch.status() == BankBranchStatus.ACTIVE).orElse(false)) {
            throw conflict("CUSTOMER_ACCOUNT_BRANCH_INVALID", "error.accounts.branch_invalid");
        }
        if (current.currentBranchId().equals(currentBranchId)) {
            return current;
        }
        if (accounts.updateCurrentBranch(accountId, currentBranchId) != 1) {
            throw conflict("CUSTOMER_ACCOUNT_BRANCH_CHANGE_CONFLICT", "error.accounts.branch_change_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT.CURRENT_BRANCH_CHANGED", "ACCOUNTS",
                accountId, "CUSTOMER_ACCOUNT", accountId, currentBranchId, current.currentBranchId().toString(),
                currentBranchId.toString(), AuditOutcome.SUCCESS, reasonCode, "ACCOUNT_CURRENT_BRANCH_CHANGED"));
        return requireAccount(accountId, false);
    }

    @Transactional
    public CustomerAccountRecord linkProduct(UUID accountId, UUID productId, String reasonCode) {
        UUID actorId = requireActor("accounts:product:assign", false);
        validateReason(reasonCode);
        CustomerAccountRecord current = requireAccount(accountId, true);
        if (current.productId() != null || current.status() != CustomerAccountStatus.PENDING_ACTIVATION) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_LINK_INVALID", "error.accounts.product_link_invalid");
        }
        AccountProductRecord product = productCatalog.find(productId, true).orElseThrow(() ->
                notFound("ACCOUNT_PRODUCT_NOT_FOUND", "error.accounts.product_not_found"));
        if (product.status() != AccountProductStatus.ACTIVE) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_NOT_ACTIVE", "error.accounts.product_not_active");
        }
        if (!product.supportedCurrencies().contains(current.baseCurrency())) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_CURRENCY_MISMATCH",
                    "error.accounts.product_currency_mismatch");
        }
        accounts.insertProductSnapshot(snapshot(accountId, product, current.baseCurrency(), current.accountType(), actorId,
                Instant.now()));
        captureInterestRateSnapshot(accountId, productId, current.baseCurrency(), actorId, Instant.now());
        feeCatalog.snapshotAccount(accountId, productId, actorId, Instant.now());
        if (accounts.assignProduct(accountId, productId) != 1) {
            throw conflict("CUSTOMER_ACCOUNT_PRODUCT_LINK_CONFLICT", "error.accounts.product_link_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT.PRODUCT_LINKED", "ACCOUNTS", productId,
                "CUSTOMER_ACCOUNT", accountId, productId, null, "LINKED", AuditOutcome.SUCCESS,
                reasonCode, "ACCOUNT_PRODUCT_LINKED"));
        return accounts.findAccount(accountId, false).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
    }

    private CustomerAccountProductSnapshot snapshot(UUID accountId, AccountProductRecord product,
            String currencyCode, CustomerType customerType, UUID actorId, Instant capturedAt) {
        return new CustomerAccountProductSnapshot(UUID.randomUUID(), accountId, product.productId(), product.productCode(),
                product.productType(), product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(),
                product.minimumBalance(), product.maximumBalance(), product.dailyCreditLimit(), product.dailyDebitLimit(), product.dailyTransactionCountLimit(),
                product.monthlyCreditLimit(), product.monthlyDebitLimit(), product.monthlyTransactionCountLimit(),
                currencyCode, customerType, capturedAt, actorId);
    }

    private void captureInterestRateSnapshot(UUID accountId, UUID productId, String currencyCode,
            UUID actorId, Instant capturedAt) {
        interestRates.findApplicable(productId, currencyCode, capturedAt.atZone(ZoneId.of("Africa/Cairo")).toLocalDate())
                .ifPresent(rate -> interestRates.insertSnapshot(accountId, productId, currencyCode, rate, actorId, capturedAt));
    }

    @Transactional(readOnly = true)
    public CustomerAccountRecord get(UUID accountId) {
        CustomerAccountRecord account = requireAccount(accountId, false);
        requireAccountRead(account, "accounts:read:own", "accounts:read:any", false);
        return account;
    }

    @Transactional(readOnly = true)
    public List<CustomerAccountRecord> listAccessible() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = principal(authentication);
        if (actor == null || !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT")) {
            throw new AccessDeniedException("The account data classification does not allow this access");
        }
        if (hasAuthority(authentication, "accounts:read:any")) {
            return accounts.findAllAccounts();
        }
        if (!hasAuthority(authentication, "accounts:read:own")) {
            throw new AccessDeniedException("The required customer-account read authority is missing");
        }
        return accounts.findAccountsForOwner(actor.getUserId());
    }

    @Transactional(readOnly = true)
    public AccountBalance readBalance(UUID accountId) {
        CustomerAccountRecord account = requireAccount(accountId, false);
        requireAccountRead(account, "accounts:balance:read:own", "accounts:balance:read:any", true);
        return calculateAndReconcile(account);
    }

    @Transactional(readOnly = true)
    public CustomerAccountStatementPage readStatement(UUID accountId, LocalDate fromDate, LocalDate toDate,
            int page, int size) {
        return readStatement(accountId, fromDate, toDate, null, null, page, size);
    }

    @Transactional(readOnly = true)
    public CustomerAccountStatementPage readStatement(UUID accountId, LocalDate fromDate, LocalDate toDate,
            String side, String entryStatus, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw badRequest("CUSTOMER_ACCOUNT_REQUEST_INVALID", "error.accounts.request_invalid");
        }
        if ((fromDate == null) != (toDate == null) || (fromDate != null && fromDate.isAfter(toDate))) {
            throw badRequest("CUSTOMER_ACCOUNT_STATEMENT_PERIOD_INVALID",
                    "error.accounts.statement_period_invalid");
        }
        if (side != null && !Set.of("DEBIT", "CREDIT").contains(side)) {
            throw badRequest("CUSTOMER_ACCOUNT_REQUEST_INVALID", "error.accounts.request_invalid");
        }
        if (entryStatus != null && !Set.of("POSTED", "REVERSED").contains(entryStatus)) {
            throw badRequest("CUSTOMER_ACCOUNT_REQUEST_INVALID", "error.accounts.request_invalid");
        }
        CustomerAccountRecord account = requireAccount(accountId, false);
        requireAccountRead(account, "accounts:read:own", "accounts:read:any", false);
        Instant fromInclusive = fromDate == null ? null : fromDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant toExclusive = toDate == null ? null : toDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        BigDecimal openingBalance = fromInclusive == null ? null
                : accounts.statementBalanceBefore(account.accountId(), fromInclusive);
        BigDecimal closingBalance = toExclusive == null ? null
                : accounts.statementBalanceAt(account.accountId(), toExclusive);
        return new CustomerAccountStatementPage(
                accounts.findStatementPage(account.accountId(), fromInclusive, toExclusive, side, entryStatus, page, size),
                accounts.countStatementEntries(account.accountId(), fromInclusive, toExclusive, side, entryStatus), page, size,
                fromDate, toDate, openingBalance, closingBalance);
    }

    @Transactional
    public CustomerAccountRecord activate(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:activate",
                Set.of(CustomerAccountStatus.PENDING_ACTIVATION), CustomerAccountStatus.ACTIVE,
                "ACCOUNT_ACTIVATE", "ACTIVATE", false);
    }

    @Transactional
    public CustomerAccountRecord freeze(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:freeze",
                Set.of(CustomerAccountStatus.ACTIVE), CustomerAccountStatus.FROZEN,
                "ACCOUNT_FREEZE", "FREEZE", false);
    }

    @Transactional
    public CustomerAccountRecord reactivate(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:reactivate",
                Set.of(CustomerAccountStatus.FROZEN, CustomerAccountStatus.DORMANT), CustomerAccountStatus.ACTIVE,
                "ACCOUNT_REACTIVATE", "REACTIVATE", false);
    }

    @Transactional
    public CustomerAccountRecord markDormant(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:dormant",
                Set.of(CustomerAccountStatus.ACTIVE), CustomerAccountStatus.DORMANT,
                "ACCOUNT_DORMANT", "DORMANT", false);
    }

    @Transactional
    public CustomerAccountRecord block(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:block",
                Set.of(CustomerAccountStatus.ACTIVE, CustomerAccountStatus.FROZEN, CustomerAccountStatus.DORMANT),
                CustomerAccountStatus.BLOCKED, "ACCOUNT_BLOCK", "BLOCK", true);
    }

    @Transactional
    public CustomerAccountRecord unblock(UUID accountId, UUID workflowRequestId, String reasonCode) {
        return transition(accountId, workflowRequestId, reasonCode, "accounts:unblock",
                Set.of(CustomerAccountStatus.BLOCKED), CustomerAccountStatus.ACTIVE,
                "ACCOUNT_UNBLOCK", "UNBLOCK", true);
    }

    @Transactional
    public CustomerAccountRecord close(UUID accountId, UUID workflowRequestId, String reasonCode) {
        UUID actorId = requireActor("accounts:close", true);
        validateReason(reasonCode);
        CustomerAccountRecord current = requireAccount(accountId, true);
        if (!workflows.isApprovedForResource(workflowRequestId, "ACCOUNT_CLOSE", "CUSTOMER_ACCOUNT", accountId)) {
            throw conflict("CUSTOMER_ACCOUNT_APPROVAL_REQUIRED", "error.accounts.approval_required");
        }
        if (current.status() == CustomerAccountStatus.CLOSED) {
            throw conflict("CUSTOMER_ACCOUNT_STATE_INVALID", "error.accounts.state_invalid");
        }
        if (balanceHolds.hasActiveReservations(accountId)) {
            throw conflict("CUSTOMER_ACCOUNT_ACTIVE_BALANCE_RESERVATIONS", "error.accounts.active_balance_reservations");
        }
        AccountBalance balance = calculateAndReconcile(current);
        if (balance.hasPendingLedgerEntries()) {
            throw conflict("CUSTOMER_ACCOUNT_PENDING_LEDGER_ENTRIES", "error.accounts.pending_ledger_entries");
        }
        if (balance.amount().signum() != 0) {
            throw conflict("CUSTOMER_ACCOUNT_NONZERO_BALANCE", "error.accounts.nonzero_balance");
        }
        return applyTransition(current, workflowRequestId, actorId, reasonCode,
                CustomerAccountStatus.CLOSED, "CLOSE");
    }

    private CustomerAccountRecord transition(UUID accountId, UUID workflowRequestId, String reasonCode,
            String authority, Set<CustomerAccountStatus> expected, CustomerAccountStatus next,
            String requestType, String actionType, boolean requireBalanceClassification) {
        UUID actorId = requireActor(authority, requireBalanceClassification);
        validateReason(reasonCode);
        CustomerAccountRecord current = requireAccount(accountId, true);
        if (!expected.contains(current.status())) {
            throw conflict("CUSTOMER_ACCOUNT_STATE_INVALID", "error.accounts.state_invalid");
        }
        if (!workflows.isApprovedForResource(workflowRequestId, requestType, "CUSTOMER_ACCOUNT", accountId)) {
            throw conflict("CUSTOMER_ACCOUNT_APPROVAL_REQUIRED", "error.accounts.approval_required");
        }
        if (next == CustomerAccountStatus.ACTIVE) {
            requireActivationEligibility(current);
        }
        return applyTransition(current, workflowRequestId, actorId, reasonCode, next, actionType);
    }

    private CustomerAccountRecord applyTransition(CustomerAccountRecord current, UUID workflowRequestId,
            UUID actorId, String reasonCode, CustomerAccountStatus next, String actionType) {
        try {
            accounts.insertWorkflowAction(workflowRequestId, current.accountId(), actionType, actorId);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("CUSTOMER_ACCOUNT_WORKFLOW_ALREADY_USED", "error.accounts.workflow_already_used");
        }
        if (accounts.updateStatus(current.accountId(), next, workflowRequestId) != 1) {
            throw conflict("CUSTOMER_ACCOUNT_STATE_INVALID", "error.accounts.state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT." + actionType, "ACCOUNTS",
                workflowRequestId, "CUSTOMER_ACCOUNT", current.accountId(), workflowRequestId,
                current.status().name(), next.name(), AuditOutcome.SUCCESS, reasonCode,
                "ACCOUNT_" + actionType));
        return accounts.findAccount(current.accountId(), false).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
    }

    private void requireActivationEligibility(CustomerAccountRecord account) {
        CustomerAccountHolderEligibility holder = customerEligibility.findHolder(account.customerProfileId())
                .orElseThrow(() -> notFound("CUSTOMER_ACCOUNT_CUSTOMER_NOT_FOUND", "error.accounts.customer_not_found"));
        if (holder.identityStatus() != IdentityUserStatus.ACTIVE) {
            throw conflict("CUSTOMER_ACCOUNT_IDENTITY_INACTIVE", "error.accounts.identity_inactive");
        }
        if (kycEligibility.hasAccountOpeningRestriction(account.customerProfileId())) {
            throw conflict("CUSTOMER_ACCOUNT_COMPLIANCE_RESTRICTED", "error.accounts.compliance_restricted");
        }
        if (!kycEligibility.hasCurrentApprovedCase(account.customerProfileId())) {
            throw conflict("CUSTOMER_ACCOUNT_KYC_NOT_APPROVED", "error.accounts.kyc_not_approved");
        }
    }

    private AccountBalance calculateAndReconcile(CustomerAccountRecord account) {
        BigDecimal accountBalance = ledger.customerAccountSubledgerBalance(account.accountId(), account.baseCurrency());
        BigDecimal subledgerTotal = ledger.customerSubledgersTotal(
                account.ledgerControlAccountId(), account.baseCurrency());
        BigDecimal generalLedgerBalance = ledger.generalLedgerBalance(
                account.ledgerControlAccountId(), account.baseCurrency());
        if (subledgerTotal.compareTo(generalLedgerBalance) != 0) {
            throw conflict("CUSTOMER_ACCOUNT_RECONCILIATION_FAILED", "error.accounts.reconciliation_failed");
        }
        return new AccountBalance(account, accountBalance, ledger.hasPendingCustomerEntries(account.accountId()));
    }

    private CustomerAccountRecord requireAccount(UUID accountId, boolean lock) {
        if (accountId == null) {
            throw notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found");
        }
        return accounts.findAccount(accountId, lock).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
    }

    private void requireAccountRead(CustomerAccountRecord account, String ownAuthority,
            String anyAuthority, boolean requireBalanceClassification) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal principal = principal(authentication);
        if (principal == null || !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT")
                || (requireBalanceClassification && !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT_BALANCE"))) {
            throw new AccessDeniedException("The account data classification does not allow this access");
        }
        if (hasAuthority(authentication, anyAuthority)) {
            return;
        }
        if (!hasAuthority(authentication, ownAuthority) || !principal.getUserId().equals(account.ownerIdentityUserId())) {
            throw new AccessDeniedException("The account is not visible to this identity");
        }
    }

    private UUID requireActor(String authority, boolean requireBalanceClassification) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal principal = principal(authentication);
        if (principal == null || !hasAuthority(authentication, authority)) {
            throw new AccessDeniedException("The required customer-account authority is missing");
        }
        if (!privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT")
                || (requireBalanceClassification
                        && !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT_BALANCE"))) {
            throw new AccessDeniedException("The account data classification does not allow this operation");
        }
        return principal.getUserId();
    }

    private IdentityPrincipal principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal identityPrincipal)) {
            return null;
        }
        return identityPrincipal;
    }

    private boolean hasAuthority(Authentication authentication, String required) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> required.equals(authority.getAuthority()));
    }

    private void validateReason(String reasonCode) {
        if (reasonCode == null || !REASON.matcher(reasonCode).matches()) {
            throw badRequest("CUSTOMER_ACCOUNT_REQUEST_INVALID", "error.accounts.request_invalid");
        }
    }

    private CustomerAccountException notFound(String code, String key) {
        return new CustomerAccountException(HttpStatus.NOT_FOUND, code, key);
    }

    private CustomerAccountException badRequest(String code, String key) {
        return new CustomerAccountException(HttpStatus.BAD_REQUEST, code, key);
    }

    private CustomerAccountException conflict(String code, String key) {
        return new CustomerAccountException(HttpStatus.CONFLICT, code, key);
    }

    public record AccountBalance(CustomerAccountRecord account, BigDecimal amount, boolean hasPendingLedgerEntries) {
    }
}
