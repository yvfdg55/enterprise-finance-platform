package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.ledger.application.CreateLedgerAccount;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerAccountService;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.loan.application.LoanApplicationService;
import com.example.platform.loan.application.LoanLifecycleService;
import com.example.platform.loan.application.LoanDemoProductVersionService;
import com.example.platform.loan.api.CreateLoanDemoProductVersionRequest;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@ActiveProfiles("test")
class LoanLifecycleIntegrationTests {
    private static final String CURRENCY = "EGP";
    private static final Set<String> BORROWER = Set.of("loans:apply:own", "loans:read:own",
            "loans:contract:accept:own", "loans:simulate:repay:own", "customer:create:own",
            "workflow:requests:create", "accounts:open", "accounts:activate",
            "accounts:read:own", "accounts:balance:read:own",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> LOAN_REVIEWER = Set.of("loans:review", "loans:offer:approve",
            "accounts:approve", "accounts:activate", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive");
    private static final Set<String> OFFER_MAKER = Set.of("loans:offer:create", "workflow:requests:create:any",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> OPERATOR = Set.of("loans:simulate:disburse", "loans:simulate:reverse",
            "ledger:entries:reverse", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive");
    private static final Set<String> PLATFORM = Set.of("ledger:currency:policy:manage", "ledger:accounts:manage",
            "ledger:accounts:read", "ledger:entries:create", "ledger:entries:post",
            "accounts:ledger-mappings:manage", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive", "accounts:balance:reservation:capture:any");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileRepository profiles;
    @Autowired private CustomerAccountService accounts;
    @Autowired private CustomerAccountLedgerMappingService mappings;
    @Autowired private WorkflowService workflows;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private LedgerAccountService ledgerAccountService;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private LedgerJournalService journals;
    @Autowired private LoanApplicationService loanApplications;
    @Autowired private LoanLifecycleService loanLifecycle;
    @Autowired private LoanDemoProductVersionService demoProducts;

    private UUID posterId;
    private UUID controlAccountId;
    private UUID offsetAccountId;
    private UUID productId;

    @BeforeEach
    void prepare() {
        SecurityContextHolder.clearContext();
        jdbc.update("UPDATE privacy_data_categories SET classification = 'HIGHLY_SENSITIVE', active = TRUE "
                + "WHERE category_code IN ('LOAN_APPLICATION','LOAN_OFFER','LOAN_CONTRACT','LOAN_REPAYMENT')");
        posterId = actor(PLATFORM);
        setActor(posterId);
        currencies.configure(CURRENCY, 2, RoundingMode.HALF_UP);
        productId = createAccountProduct("TEST_LOAN_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        controlAccountId = findOrCreateLedgerAccount("TEST.LOANS.CUSTOMER.CONTROL", LedgerAccountType.LIABILITY,
                "Synthetic customer account control", "حساب تحكم عميل اصطناعي");
        offsetAccountId = findOrCreateLedgerAccount("TEST.LOANS.FUNDING.OFFSET", LedgerAccountType.ASSET,
                "Synthetic funding offset", "مقابل تمويل اصطناعي");
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM customer_account_ledger_mappings "
                + "WHERE account_type = 'INDIVIDUAL' AND currency_code = ?", Integer.class, CURRENCY);
        if (count == null || count == 0) {
            mappings.configure(CustomerType.INDIVIDUAL, CURRENCY, controlAccountId);
        }
        controlAccountId = jdbc.queryForObject("SELECT ledger_control_account_id FROM customer_account_ledger_mappings "
                + "WHERE account_type = 'INDIVIDUAL' AND currency_code = ?", UUID.class, CURRENCY);
    }

    @AfterEach
    void cleanupSecurity() { SecurityContextHolder.clearContext(); }

    @Test
    void approvedOfferDisbursementRepaymentPayoffAndReversalAreAtomicAndIdempotent() throws Exception {
        Fixture fixture = activeAccount(new BigDecimal("500.00"));
        setActor(fixture.owner());
        var application = loanApplications.apply(new BigDecimal("1000.00"), CURRENCY, 12,
                "loan-application-" + UUID.randomUUID());

        setActor(fixture.approver());
        workflows.approve(application.workflowRequestId(), "LOAN_REQUEST_REVIEWED");

        UUID productManager = actor(Set.of("loans:products:manage", "privacy:data:access:highly_sensitive"));
        setActor(productManager);
        String testProductCode = "EGP_LOAN_TEST";
        var initialTestPolicy = demoProducts.create(new CreateLoanDemoProductVersionRequest(testProductCode,
                CURRENCY, new BigDecimal("100.00"), new BigDecimal("10000.00"), 3, 24,
                new BigDecimal("0.05"), new BigDecimal("0.01")));
        assertEquals(1, initialTestPolicy.version());
        var productVersion = demoProducts.create(new CreateLoanDemoProductVersionRequest(testProductCode,
                CURRENCY, new BigDecimal("100.00"), new BigDecimal("10000.00"), 3, 24,
                new BigDecimal("0.12"), BigDecimal.ZERO));
        assertEquals(2, productVersion.version());
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE loan_demo_products SET annual_rate = 0.20 "
                + "WHERE product_code = ? AND version_no = ?", testProductCode, productVersion.version()));

        UUID offerMaker = actor(OFFER_MAKER);
        setActor(offerMaker);
        var offer = loanLifecycle.createOffer(application.loanApplicationId(), testProductCode,
                "loan-offer-" + UUID.randomUUID());
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE loan_offers SET annual_rate = 0.20 "
                + "WHERE offer_id = ?", offer.offerId()));
        assertEquals("PENDING", offer.approvalStatus());
        assertEquals(12, offer.schedule().size());
        assertEquals(new BigDecimal("1000.00"), offer.principal());
        assertEquals(new BigDecimal("0.12000000"), offer.annualRate().setScale(8));

        setActor(fixture.approver());
        workflows.approve(offer.approvalWorkflowId(), "LOAN_OFFER_REVIEWED");

        setActor(fixture.owner());
        var signed = loanLifecycle.acceptOffer(offer.offerId(), fixture.account().accountId(),
                "loan-contract-" + UUID.randomUUID());
        assertEquals("SIGNED", signed.status());
        assertEquals(12, signed.schedule().size());

        setActor(actor(OPERATOR));
        var active = loanLifecycle.disburse(signed.contractId());
        assertEquals("ACTIVE", active.status());
        assertNotNull(active.disbursementLedgerEntryId());
        var disbursementReplay = loanLifecycle.disburse(signed.contractId());
        assertEquals(active.disbursementLedgerEntryId(), disbursementReplay.disbursementLedgerEntryId());

        jdbc.update("UPDATE loan_installments SET due_date = CURRENT_DATE - INTERVAL '1 day' "
                + "WHERE contract_id = ? AND installment_no = 1", signed.contractId());
        String paymentKey = "loan-repayment-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        var raced = new ArrayList<Future<com.example.platform.loan.api.LoanLifecycleApiModels.RepaymentResponse>>();
        com.example.platform.loan.api.LoanLifecycleApiModels.RepaymentResponse firstPayment;
        try {
            for (int i = 0; i < 8; i++) {
                raced.add(pool.submit(() -> {
                    setActor(fixture.owner());
                    try { return loanLifecycle.repay(signed.contractId(), offer.monthlyPayment(), paymentKey); }
                    finally { SecurityContextHolder.clearContext(); }
                }));
            }
            firstPayment = raced.get(0).get();
            for (var future : raced) assertEquals(firstPayment.ledgerEntryId(), future.get().ledgerEntryId());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, firstPayment.amount().compareTo(firstPayment.principalAmount().add(firstPayment.interestAmount())));
        setActor(fixture.owner());
        assertThrows(ResponseStatusException.class, () -> loanLifecycle.repay(signed.contractId(),
                offer.monthlyPayment().add(new BigDecimal("0.01")), paymentKey));

        var quote = loanLifecycle.quotePayoff(signed.contractId());
        assertEquals(0, quote.payoffAmount().compareTo(quote.outstandingPrincipal().add(quote.interestDue())));
        var payoff = loanLifecycle.earlyPayoff(signed.contractId(), "loan-payoff-" + UUID.randomUUID());
        assertEquals(true, payoff.earlyPayoff());
        var paid = loanLifecycle.getContract(signed.contractId());
        assertEquals("PAID", paid.status());
        assertEquals(0, paid.outstandingPrincipal().compareTo(BigDecimal.ZERO));

        setActor(actor(Set.of("loans:simulate:reverse", "loans:simulate:read:any", "ledger:entries:reverse",
                "privacy:data:access:confidential", "privacy:data:access:highly_sensitive")));
        assertThrows(ResponseStatusException.class, () -> loanLifecycle.reverseRepayment(signed.contractId(),
                firstPayment.repaymentId(), "loan-reverse-out-of-order-" + UUID.randomUUID()));
        loanLifecycle.reverseRepayment(signed.contractId(), payoff.repaymentId(), "loan-reverse-" + UUID.randomUUID());
        var restored = loanLifecycle.getContract(signed.contractId());
        assertEquals("ACTIVE", restored.status());
        assertEquals(0, restored.outstandingPrincipal().compareTo(payoff.principalAmount()));
        assertThrows(ResponseStatusException.class, () -> loanLifecycle.reverseDisbursement(signed.contractId(),
                "loan-disbursement-blocked-" + UUID.randomUUID()));
        loanLifecycle.reverseRepayment(signed.contractId(), firstPayment.repaymentId(),
                "loan-reverse-first-" + UUID.randomUUID());
        var fullyRestored = loanLifecycle.getContract(signed.contractId());
        assertEquals("ACTIVE", fullyRestored.status());
        assertEquals(0, fullyRestored.outstandingPrincipal().compareTo(new BigDecimal("1000.00")));
        String disbursementReversalKey = "loan-disbursement-reverse-" + UUID.randomUUID();
        assertEquals("CANCELLED", loanLifecycle.reverseDisbursement(signed.contractId(),
                disbursementReversalKey).status());
        assertEquals("CANCELLED", loanLifecycle.reverseDisbursement(signed.contractId(),
                disbursementReversalKey).status());
    }

    @Test
    void legacyUsdExampleProductIsRetiredAndCannotBeSelectedForNewOffers() {
        Integer activeExamples = jdbc.queryForObject("SELECT COUNT(*) FROM loan_demo_products "
                + "WHERE product_code = 'DEMO_USD_FIXED_V1' AND version_no = 1 AND active = TRUE", Integer.class);

        assertEquals(0, activeExamples);
    }

    private Fixture activeAccount(BigDecimal funding) {
        UUID owner = actor(BORROWER);
        UUID approver = actor(LOAN_REVIEWER);
        UUID profileId = createIndividualProfile(owner);
        setActor(owner);
        UUID openRequest = createWorkflow(owner, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approver);
        workflows.approve(openRequest, "ACCOUNT_OPEN_APPROVED");
        setActor(owner);
        CustomerAccountRecord account = accounts.open(profileId, productId, CURRENCY, openRequest, "ACCOUNT_OPEN");
        UUID activateRequest = createWorkflow(owner, "CUSTOMER_ACCOUNT_ACTIVATE", account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approver);
        workflows.approve(activateRequest, "ACCOUNT_ACTIVATION_APPROVED");
        insertVerifiedKyc(profileId, owner);
        setActor(owner);
        accounts.activate(account.accountId(), activateRequest, "KYC_VERIFIED");
        setActor(posterId);
        journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", account.accountId(), "TEST_FUNDING",
                List.of(new JournalLineDraft(offsetAccountId, LedgerLineSide.DEBIT, funding, "TEST_FUNDING"),
                        new JournalLineDraft(controlAccountId, LedgerLineSide.CREDIT, funding, "TEST_FUNDING"))),
                "loan-test-funding-" + UUID.randomUUID());
        return new Fixture(owner, approver, account);
    }

    private UUID createIndividualProfile(UUID ownerId) {
        return profiles.saveAndFlush(CustomerProfile.individual(users.findById(ownerId).orElseThrow(),
                "Synthetic", "Loan Borrower")).getId();
    }

    private UUID createWorkflow(UUID ownerId, String policy, UUID resourceId, String reason) {
        setActor(ownerId);
        return workflows.create(new CreateWorkflowRequest(policy, resourceId, null, reason, 60)).requestId();
    }

    private UUID createAccountProduct(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_products(product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'CURRENT_ACCOUNT', 'Loan test account', 'حساب اختبار قرض', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, id, code, posterId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)", id, CURRENCY);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", id);
        return id;
    }

    private void insertVerifiedKyc(UUID profileId, UUID ownerId) {
        UUID caseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        jdbc.update("INSERT INTO kyc_cases(id, customer_profile_id, applicant_user_id, status) "
                + "VALUES (?, ?, ?, 'APPROVED')", caseId, profileId, ownerId);
        jdbc.update("""
                INSERT INTO kyc_documents(id, case_id, document_type_code, version, storage_key,
                    detected_mime_type, file_size_bytes, sha256_hex, status, uploaded_by_user_id)
                VALUES (?, ?, 'PASSPORT', 1, ?, 'application/pdf', 32, ?, 'VERIFIED', ?)
                """, documentId, caseId, documentId + ".bin", "b".repeat(64), ownerId);
    }

    private UUID findOrCreateLedgerAccount(String code, LedgerAccountType type, String nameEn, String nameAr) {
        return ledgerAccounts.findByCode(code).map(LedgerAccountRecord::accountId).orElseGet(() ->
                ledgerAccountService.create(new CreateLedgerAccount(code, type, null, nameEn, nameAr)).accountId());
    }

    private UUID actor(Set<String> authoritySet) {
        return IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails, authoritySet);
    }
    private void setActor(UUID userId) {
        var principal = userDetails.loadPrincipalById(userId);
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private record Fixture(UUID owner, UUID approver, CustomerAccountRecord account) { }
}
