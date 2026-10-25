package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.balance.application.CustomerAccountBalancePolicyService;
import com.example.platform.balance.application.CustomerAccountBalanceService;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation;
import com.example.platform.balance.domain.CustomerAccountBalanceSnapshot;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.ledger.application.CreateLedgerAccount;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerAccountService;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class CustomerAccountBalanceIntegrationTests {

    private static final String CURRENCY = "EGP";
    private static final String CONTROL_ACCOUNT_CODE = "TEST_ACCOUNTS_CUSTOMER_CONTROL";
    private static final String OFFSET_ACCOUNT_CODE = "TEST_ACCOUNTS_FUNDING_OFFSET";
    private static final Set<String> OWNER_AUTHORITIES = Set.of(
            "workflow:requests:create", "accounts:open", "accounts:activate", "accounts:close",
            "accounts:read:own", "accounts:balance:read:own", "accounts:balance:reserve:own",
            "accounts:balance:reservation:release:own", "accounts:balance-policy:manage",
            "customer:create:own", "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            "accounts:approve", "accounts:activate", "accounts:close",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> PLATFORM_AUTHORITIES = Set.of(
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive",
            "ledger:currency:policy:manage", "ledger:accounts:manage", "ledger:accounts:read",
            "ledger:entries:create", "ledger:entries:post", "ledger:entries:reverse",
            "accounts:ledger-mappings:manage", "accounts:approve",
            "accounts:balance:reservation:capture:any");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileRepository profiles;
    @Autowired private CustomerAccountService accounts;
    @Autowired private CustomerAccountLedgerMappingService mappings;
    @Autowired private CustomerAccountBalanceService balances;
    @Autowired private CustomerAccountBalancePolicyService balancePolicies;
    @Autowired private WorkflowService workflows;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private LedgerAccountService ledgerAccounts;
    @Autowired private LedgerJournalService journals;
    @Autowired private PlatformTransactionManager transactionManager;

    private UUID posterId;
    private UUID controlAccountId;
    private UUID offsetAccountId;
    private UUID defaultProductId;

    @BeforeEach
    void prepareFixtures() {
        SecurityContextHolder.clearContext();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'CONFIDENTIAL', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT'
                """);
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'HIGHLY_SENSITIVE', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT_BALANCE'
                """);
        posterId = actor(PLATFORM_AUTHORITIES);
        setActor(posterId);
        currencies.configure(CURRENCY, 2, RoundingMode.HALF_UP);
        defaultProductId = createActiveProduct(posterId, "TEST_BALANCE_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        controlAccountId = findOrCreateLedgerAccount(CONTROL_ACCOUNT_CODE, LedgerAccountType.LIABILITY,
                "Synthetic customer balance control", "حساب تحكم أرصدة العملاء الاصطناعية");
        offsetAccountId = findOrCreateLedgerAccount(OFFSET_ACCOUNT_CODE, LedgerAccountType.ASSET,
                "Synthetic balance offset", "حساب مقابل اصطناعي للأرصدة");
        Integer mappingCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_mappings
                WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                """, Integer.class, CURRENCY);
        if (mappingCount == null || mappingCount == 0) {
            mappings.configure(CustomerType.INDIVIDUAL, CURRENCY, controlAccountId);
        }
        controlAccountId = jdbc.queryForObject("""
                SELECT ledger_control_account_id FROM customer_account_ledger_mappings
                WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                """, UUID.class, CURRENCY);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void accountingAndAvailableBalancesChangeAcrossIdempotentReservationAndRelease() {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        setActor(fixture.ownerId());
        String reserveKey = "reserve-" + UUID.randomUUID();
        var hold = balances.createReservation(fixture.account().accountId(), new BigDecimal("10.00"), CURRENCY,
                "PURCHASE_HOLD", "TEST_OPERATION", UUID.randomUUID(), null, reserveKey);
        String releaseKey = "release-" + UUID.randomUUID();
        UUID nonOwner = actor(Set.of("accounts:balance:reservation:release:own",
                "privacy:data:access:confidential", "privacy:data:access:highly_sensitive"));
        setActor(nonOwner);
        assertThrows(AccessDeniedException.class, () -> balances.releaseReservation(
                hold.reservationId(), "HOLD_CANCELLED", releaseKey));
        setActor(fixture.ownerId());
        var replay = balances.createReservation(fixture.account().accountId(), new BigDecimal("10.00"), CURRENCY,
                "PURCHASE_HOLD", "TEST_OPERATION", hold.sourceId(), null, reserveKey);
        assertEquals(hold.reservationId(), replay.reservationId());

        CustomerAccountBalanceSnapshot reserved = balances.readBalance(fixture.account().accountId());
        assertEquals(0, new BigDecimal("25.00").compareTo(reserved.accountingBalance()));
        assertEquals(0, new BigDecimal("10.00").compareTo(reserved.activeReservations()));
        assertEquals(0, new BigDecimal("15.00").compareTo(reserved.availableBalance()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "UPDATE customer_account_balance_reservations SET amount = 99.00 WHERE reservation_id = ?",
                hold.reservationId()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "DELETE FROM customer_account_balance_reservations WHERE reservation_id = ?", hold.reservationId()));
        assertThrows(CustomerAccountException.class, () -> balances.createReservation(
                fixture.account().accountId(), new BigDecimal("11.00"), CURRENCY,
                "PURCHASE_HOLD", "TEST_OPERATION", hold.sourceId(), null, reserveKey));

        UUID closeRequest = createWorkflow(fixture.ownerId(), "CUSTOMER_ACCOUNT_CLOSE",
                fixture.account().accountId(), "ACCOUNT_CLOSE");
        setActor(fixture.approverId());
        workflows.approve(closeRequest, "CLOSE_APPROVED");
        setActor(fixture.ownerId());
        CustomerAccountException closeWithHold = assertThrows(CustomerAccountException.class,
                () -> accounts.close(fixture.account().accountId(), closeRequest, "CLOSE_WITH_HOLD"));
        assertEquals("CUSTOMER_ACCOUNT_ACTIVE_BALANCE_RESERVATIONS", closeWithHold.code());

        var released = balances.releaseReservation(hold.reservationId(), "HOLD_CANCELLED", releaseKey);
        assertEquals(CustomerAccountBalanceReservation.ReservationStatus.RELEASED, released.status());
        assertEquals(CustomerAccountBalanceReservation.ReservationStatus.RELEASED,
                balances.releaseReservation(hold.reservationId(), "HOLD_CANCELLED", releaseKey).status());
        assertThrows(CustomerAccountException.class, () -> balances.releaseReservation(
                hold.reservationId(), "SECOND_RELEASE", "release-" + UUID.randomUUID()));
        CustomerAccountBalanceSnapshot afterRelease = balances.readBalance(fixture.account().accountId());
        assertEquals(0, new BigDecimal("25.00").compareTo(afterRelease.accountingBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(afterRelease.activeReservations()));
        assertEquals(0, new BigDecimal("25.00").compareTo(afterRelease.availableBalance()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'BALANCE.RESERVATION_CREATED'
                  AND subject_id = ?
                """, Integer.class, hold.reservationId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'BALANCE.RESERVATION_RELEASED'
                  AND subject_id = ?
                """, Integer.class, hold.reservationId()));
    }

    @Test
    void concurrentReservationsSerializeOnPostgresAndNeverExceedAvailableFunds() throws Exception {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        Callable<Boolean> first = concurrentReserve(fixture.ownerId(), fixture.account().accountId(), "thread-a-");
        Callable<Boolean> second = concurrentReserve(fixture.ownerId(), fixture.account().accountId(), "thread-b-");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(first);
            var b = executor.submit(second);
            int succeeded = (a.get(20, TimeUnit.SECONDS) ? 1 : 0) + (b.get(20, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, succeeded);
        }
        setActor(fixture.ownerId());
        CustomerAccountBalanceSnapshot balance = balances.readBalance(fixture.account().accountId());
        assertEquals(0, new BigDecimal("15.00").compareTo(balance.activeReservations()));
        assertEquals(0, new BigDecimal("10.00").compareTo(balance.availableBalance()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE account_id = ? AND status = 'ACTIVE'
                """, Integer.class, fixture.account().accountId()));
    }

    @Test
    void captureAndJournalPostingAreAtomicAndRequireAnExactPostedDebit() {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        setActor(fixture.ownerId());
        var hold = balances.createReservation(fixture.account().accountId(), new BigDecimal("10.00"), CURRENCY,
                "PURCHASE_HOLD", "TEST_OPERATION", UUID.randomUUID(), null,
                "reserve-" + UUID.randomUUID());
        String failedPostKey = "capture-rollback-" + UUID.randomUUID();
        int entriesBeforeFailedCapture = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ?
                """, Integer.class, fixture.account().accountId());
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        setActor(posterId);
        assertThrows(CustomerAccountException.class, () -> transaction.execute(status -> {
            var wrongDebit = postDebit(fixture.account().accountId(), new BigDecimal("9.00"), failedPostKey);
            return balances.captureReservation(hold.reservationId(), wrongDebit.entryId(),
                    "CAPTURE_MISMATCH", "capture-" + UUID.randomUUID());
        }));
        assertEquals(entriesBeforeFailedCapture, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ?
                """, Integer.class, fixture.account().accountId()));
        assertEquals(CustomerAccountBalanceReservation.ReservationStatus.ACTIVE,
                jdbc.queryForObject("SELECT status FROM customer_account_balance_reservations WHERE reservation_id = ?",
                        (rs, row) -> CustomerAccountBalanceReservation.ReservationStatus.valueOf(rs.getString(1)),
                        hold.reservationId()));

        String captureKey = "capture-" + UUID.randomUUID();
        var captured = transaction.execute(status -> {
            var debit = postDebit(fixture.account().accountId(), new BigDecimal("10.00"),
                    "capture-debit-" + UUID.randomUUID());
            return balances.captureReservation(hold.reservationId(), debit.entryId(),
                    "CAPTURED_BY_POSTING", captureKey);
        });
        assertEquals(CustomerAccountBalanceReservation.ReservationStatus.CAPTURED, captured.status());
        assertEquals(captured.reservationId(), balances.captureReservation(hold.reservationId(),
                captured.captureLedgerEntryId(), "CAPTURED_BY_POSTING", captureKey).reservationId());
        setActor(fixture.ownerId());
        CustomerAccountBalanceSnapshot balance = balances.readBalance(fixture.account().accountId());
        assertEquals(0, new BigDecimal("15.00").compareTo(balance.accountingBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(balance.activeReservations()));
        assertEquals(0, new BigDecimal("15.00").compareTo(balance.availableBalance()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'BALANCE.RESERVATION_CAPTURED'
                  AND subject_id = ?
                """, Integer.class, hold.reservationId()));
    }

    @Test
    void policyChangeRequiresMatchingApprovalAndCurrencyAmountsAreNotMixed() {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        assertEquals(false, jdbc.queryForObject("""
                SELECT negative_balance_allowed FROM customer_account_balance_policy_versions p
                JOIN customer_account_balance_policy_heads h ON h.policy_id = p.policy_id
                WHERE h.account_id = ?
                """, Boolean.class, fixture.account().accountId()));
        assertEquals(0, BigDecimal.ZERO.compareTo(jdbc.queryForObject("""
                SELECT overdraft_limit FROM customer_account_balance_policy_versions p
                JOIN customer_account_balance_policy_heads h ON h.policy_id = p.policy_id
                WHERE h.account_id = ?
                """, BigDecimal.class, fixture.account().accountId())));
        UUID policyRequest = createWorkflow(fixture.ownerId(), "CUSTOMER_ACCOUNT_BALANCE_POLICY",
                fixture.account().accountId(), "BALANCE_POLICY_CHANGE");
        setActor(fixture.approverId());
        workflows.approve(policyRequest, "BALANCE_POLICY_APPROVED");
        setActor(fixture.ownerId());
        var policy = balancePolicies.configure(fixture.account().accountId(), true,
                new BigDecimal("20.00"), policyRequest, "ALLOW_APPROVED_OVERDRAFT");
        assertEquals(2, policy.version());
        assertEquals(0, new BigDecimal("20.00").compareTo(policy.overdraftLimit()));
        assertEquals(policy.policyId(), balancePolicies.configure(fixture.account().accountId(), true,
                new BigDecimal("20.00"), policyRequest, "ALLOW_APPROVED_OVERDRAFT").policyId());
        assertThrows(CustomerAccountException.class, () -> balancePolicies.configure(
                fixture.account().accountId(), true, new BigDecimal("21.00"),
                policyRequest, "ALLOW_APPROVED_OVERDRAFT"));
        assertEquals(0, new BigDecimal("45.00").compareTo(balances.readBalance(fixture.account().accountId())
                .availableBalance()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'BALANCE.POLICY_CHANGED'
                  AND subject_id = ?
                """, Integer.class, fixture.account().accountId()));
        CustomerAccountException currencyMismatch = assertThrows(CustomerAccountException.class,
                () -> balances.createReservation(fixture.account().accountId(), new BigDecimal("1.00"), "USD",
                        "PURCHASE_HOLD", "TEST_OPERATION", UUID.randomUUID(), null,
                        "reserve-currency-" + UUID.randomUUID()));
        assertEquals("BALANCE_CURRENCY_MISMATCH", currencyMismatch.code());

        UUID unapproved = createWorkflow(fixture.ownerId(), "CUSTOMER_ACCOUNT_BALANCE_POLICY",
                fixture.account().accountId(), "BALANCE_POLICY_CHANGE");
        CustomerAccountException approvalRequired = assertThrows(CustomerAccountException.class,
                () -> balancePolicies.configure(fixture.account().accountId(), false,
                        BigDecimal.ZERO.setScale(2), unapproved, "REMOVE_OVERDRAFT"));
        assertEquals("BALANCE_POLICY_APPROVAL_REQUIRED", approvalRequired.code());
    }

    @Test
    void expiredReservationReturnsAvailableFundsAndPostingCannotCrossTheBalanceFloor() throws Exception {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        setActor(fixture.ownerId());
        var expiring = balances.createReservation(fixture.account().accountId(), new BigDecimal("10.00"), CURRENCY,
                "PURCHASE_HOLD", "TEST_OPERATION", UUID.randomUUID(), Instant.now().plusMillis(1200),
                "reserve-expiry-" + UUID.randomUUID());
        Thread.sleep(1400);
        CustomerAccountBalanceSnapshot snapshot = balances.readBalance(fixture.account().accountId());
        assertEquals(0, BigDecimal.ZERO.compareTo(snapshot.activeReservations()));
        assertEquals(0, new BigDecimal("25.00").compareTo(snapshot.availableBalance()));
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM customer_account_balance_reservations "
                + "WHERE reservation_id = ?", String.class, expiring.reservationId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'BALANCE.RESERVATION_EXPIRED'
                  AND subject_id = ? AND actor_type = 'SYSTEM'
                """, Integer.class, expiring.reservationId()));

        int entriesBeforeRejectedDebit = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ? AND status = 'POSTED'
                """, Integer.class, fixture.account().accountId());
        setActor(posterId);
        assertThrows(CustomerAccountException.class,
                () -> postDebit(fixture.account().accountId(), new BigDecimal("26.00"),
                        "overdraw-attempt-" + UUID.randomUUID()));
        assertEquals(entriesBeforeRejectedDebit, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ? AND status = 'POSTED'
                """, Integer.class, fixture.account().accountId()));
    }

    @Test
    void balanceOperationsRequireHighlySensitiveDataAccessAndExplicitAuthorities() {
        Fixture fixture = activeAccount(new BigDecimal("25.00"));
        UUID restrictedActor = actor(Set.of("accounts:balance:read:own", "accounts:balance:reserve:own",
                "privacy:data:access:confidential"));
        setActor(restrictedActor);
        assertThrows(AccessDeniedException.class, () -> balances.readBalance(fixture.account().accountId()));
        assertThrows(AccessDeniedException.class, () -> balances.createReservation(fixture.account().accountId(),
                new BigDecimal("1.00"), CURRENCY, "PURCHASE_HOLD", "TEST_OPERATION", UUID.randomUUID(), null,
                "unauthorized-" + UUID.randomUUID()));
    }

    private Callable<Boolean> concurrentReserve(UUID ownerId, UUID accountId, String prefix) {
        return () -> {
            setActor(ownerId);
            try {
                balances.createReservation(accountId, new BigDecimal("15.00"), CURRENCY,
                        "CONCURRENT_HOLD", "TEST_OPERATION", UUID.randomUUID(), null,
                        prefix + UUID.randomUUID());
                return true;
            } catch (CustomerAccountException exception) {
                assertEquals("BALANCE_INSUFFICIENT_AVAILABLE", exception.code());
                return false;
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private Fixture activeAccount(BigDecimal fundingAmount) {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequest, "OPEN_APPROVED");
        setActor(ownerId);
        CustomerAccountRecord account = accounts.open(profileId, defaultProductId, CURRENCY, openRequest, "ACCOUNT_OPEN");
        UUID activationRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequest, "ACTIVATION_APPROVED");
        insertVerifiedKycCase(profileId, ownerId);
        accounts.activate(account.accountId(), activationRequest, "KYC_VERIFIED");
        if (fundingAmount.signum() > 0) {
            setActor(posterId);
            postFunding(account.accountId(), fundingAmount, "funding-" + UUID.randomUUID());
        }
        return new Fixture(ownerId, approverId, account);
    }

    private UUID createIndividualProfile(UUID ownerId) {
        IdentityUser owner = users.findById(ownerId).orElseThrow();
        return profiles.saveAndFlush(CustomerProfile.individual(owner, "Synthetic", "Balance Holder")).getId();
    }

    private UUID createActiveProduct(UUID actorId, String code) {
        UUID productId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_products(
                    product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'CURRENT_ACCOUNT', 'Balance product', 'منتج أرصدة', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, productId, code, actorId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)",
                productId, CURRENCY);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", productId);
        return productId;
    }

    private UUID createWorkflow(UUID ownerId, String policyCode, UUID resourceId, String reasonCode) {
        setActor(ownerId);
        return workflows.create(new CreateWorkflowRequest(policyCode, resourceId, null, reasonCode, 60)).requestId();
    }

    private void insertVerifiedKycCase(UUID profileId, UUID ownerId) {
        UUID caseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kyc_cases(id, customer_profile_id, applicant_user_id, status)
                VALUES (?, ?, ?, 'APPROVED')
                """, caseId, profileId, ownerId);
        jdbc.update("""
                INSERT INTO kyc_documents(id, case_id, document_type_code, version, storage_key,
                    detected_mime_type, file_size_bytes, sha256_hex, status, uploaded_by_user_id)
                VALUES (?, ?, 'PASSPORT', 1, ?, 'application/pdf', 32, ?, 'VERIFIED', ?)
                """, documentId, caseId, documentId + ".bin", "a".repeat(64), ownerId);
    }

    private void postFunding(UUID customerAccountId, BigDecimal amount, String idempotencyKey) {
        journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", customerAccountId,
                "BALANCE_FUNDING", List.of(
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.DEBIT, amount, "BALANCE_FUNDING"),
                        new JournalLineDraft(controlAccountId, LedgerLineSide.CREDIT, amount, "BALANCE_FUNDING"))),
                idempotencyKey);
    }

    private com.example.platform.ledger.domain.LedgerEntryRecord postDebit(
            UUID customerAccountId, BigDecimal amount, String idempotencyKey) {
        return journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", customerAccountId,
                "BALANCE_CAPTURE", List.of(
                        new JournalLineDraft(controlAccountId, LedgerLineSide.DEBIT, amount, "BALANCE_CAPTURE"),
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.CREDIT, amount, "BALANCE_CAPTURE"))),
                idempotencyKey);
    }

    private UUID findOrCreateLedgerAccount(String code, LedgerAccountType type, String nameEn, String nameAr) {
        List<UUID> matches = jdbc.query("SELECT account_id FROM ledger_accounts WHERE account_code = ?",
                (rs, row) -> rs.getObject(1, UUID.class), code);
        if (!matches.isEmpty()) {
            return matches.getFirst();
        }
        return ledgerAccounts.create(new CreateLedgerAccount(code, type, null, nameEn, nameAr)).accountId();
    }

    private UUID actor(Set<String> authorities) {
        return IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails, authorities);
    }

    private void setActor(UUID userId) {
        SecurityContextHolder.getContext().setAuthentication(authenticationFor(userId));
    }

    private Authentication authenticationFor(UUID userId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(userId);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private record Fixture(UUID ownerId, UUID approverId, CustomerAccountRecord account) {
    }
}
