package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.customer.domain.CustomerProfile;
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
import com.example.platform.transactionengine.application.FinancialOperationCommand;
import com.example.platform.transactionengine.application.FinancialOperationContext;
import com.example.platform.transactionengine.application.FinancialOperationResult;
import com.example.platform.transactionengine.application.FinancialOperationService;
import com.example.platform.transactionengine.domain.FinancialOperationException;
import com.example.platform.transactionengine.domain.FinancialOperationRecord;
import com.example.platform.transactionengine.domain.FinancialOperationStatus;
import com.example.platform.workflow.application.WorkflowService;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class FinancialOperationEngineIntegrationTests {

    private static final String CURRENCY = "EGP";
    private static final String CONTROL_CODE = "TX_ENGINE_CUSTOMER_CONTROL";
    private static final String OFFSET_CODE = "TX_ENGINE_OFFSET";
    private static final Set<String> OWNER_AUTHORITIES = Set.of(
            "workflow:requests:create", "accounts:open", "accounts:activate", "customer:create:own",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> PLATFORM_AUTHORITIES = Set.of(
            "transaction:operations:create", "transaction:operations:create:any", "transaction:operations:process",
            "transaction:operations:retry", "transaction:operations:retry:any",
            "transaction:operations:read:own", "transaction:operations:read:any",
            "accounts:approve", "accounts:activate", "accounts:ledger-mappings:manage",
            "accounts:balance:read:any", "accounts:balance:reserve:any",
            "accounts:balance:reservation:capture:any",
            "customer:create:own", "privacy:data:access:confidential", "privacy:data:access:highly_sensitive",
            "ledger:currency:policy:manage", "ledger:accounts:manage", "ledger:accounts:read",
            "ledger:entries:create", "ledger:entries:post", "ledger:entries:reverse");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileRepository profiles;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private CustomerAccountLedgerMappingService mappings;
    @Autowired private com.example.platform.balance.application.CustomerAccountBalanceService balances;
    @Autowired private WorkflowService workflows;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private LedgerAccountService ledgerAccounts;
    @Autowired private LedgerJournalService journals;
    @Autowired private FinancialOperationService operations;

    private UUID platformId;
    private UUID ownerId;
    private UUID accountId;
    private UUID controlAccountId;
    private UUID offsetAccountId;
    private UUID defaultProductId;

    @BeforeEach
    void prepareSyntheticAccount() {
        SecurityContextHolder.clearContext();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'CONFIDENTIAL', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'TRANSACTION_OPERATION'
                """);
        platformId = actor(PLATFORM_AUTHORITIES);
        setActor(platformId);
        currencies.configure(CURRENCY, 2, RoundingMode.HALF_UP);
        defaultProductId = createActiveProduct(platformId, "TEST_TX_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        controlAccountId = findOrCreateLedgerAccount(CONTROL_CODE, LedgerAccountType.LIABILITY,
                "Synthetic transaction control", "حساب تحكم اصطناعي للعمليات");
        offsetAccountId = findOrCreateLedgerAccount(OFFSET_CODE, LedgerAccountType.ASSET,
                "Synthetic transaction offset", "حساب مقابل اصطناعي للعمليات");
        Integer mappingsCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_mappings
                WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                """, Integer.class, CURRENCY);
        if (mappingsCount == null || mappingsCount == 0) {
            mappings.configure(CustomerType.INDIVIDUAL, CURRENCY, controlAccountId);
        }
        controlAccountId = jdbc.queryForObject("""
                SELECT ledger_control_account_id FROM customer_account_ledger_mappings
                WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                """, UUID.class, CURRENCY);

        ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(Set.of("accounts:approve", "accounts:activate",
                "privacy:data:access:confidential", "privacy:data:access:highly_sensitive"));
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequest, "OPEN_APPROVED");
        setActor(ownerId);
        CustomerAccountRecord account = customerAccounts.open(profileId, defaultProductId, CURRENCY, openRequest, "ACCOUNT_OPEN");
        UUID activationRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequest, "ACTIVATION_APPROVED");
        insertVerifiedKycCase(profileId, ownerId);
        setActor(platformId);
        customerAccounts.activate(account.accountId(), activationRequest, "KYC_VERIFIED");
        accountId = account.accountId();
        postFunding(accountId, new BigDecimal("25.00"), "tx-engine-funding-" + UUID.randomUUID());
        setActor(platformId);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void idempotencyReturnsPriorOperationAndRejectsDifferentPayload() {
        FinancialOperationCommand command = command("engine-idem-" + UUID.randomUUID(), new BigDecimal("5.00"), true);
        FinancialOperationRecord first = operations.initiate(command);
        FinancialOperationRecord replay = operations.initiate(command);
        assertEquals(first.operationId(), replay.operationId());
        assertEquals(FinancialOperationStatus.INITIATED, replay.status());

        FinancialOperationCommand changed = new FinancialOperationCommand(command.operationType(), command.sourceType(),
                command.sourceId(), command.referenceType(), command.referenceId(), command.customerAccountId(),
                new BigDecimal("6.00"), command.currencyCode(), command.requiresAvailableFunds(),
                command.requestFingerprint(), command.idempotencyKey());
        FinancialOperationException conflict = assertThrows(FinancialOperationException.class,
                () -> operations.initiate(changed));
        assertEquals("TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT", conflict.errorCode());
    }

    @Test
    void successfulProcessingCapturesReservationPostsLedgerAndAuditsStagesAtomically() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-success-" + UUID.randomUUID(), new BigDecimal("5.00"), true));
        FinancialOperationRecord completed = operations.execute(operation.operationId(), this::postAndCapture);

        assertEquals(FinancialOperationStatus.COMPLETED, completed.status());
        assertNotNull(completed.ledgerEntryId());
        assertNotNull(completed.reservationId());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE entry_id = ? AND status = 'POSTED' AND source_code = 'CUSTOMER_ACCOUNT' AND source_id = ?
                """, Integer.class, completed.ledgerEntryId(), accountId));
        assertEquals("CAPTURED", jdbc.queryForObject("""
                SELECT status FROM customer_account_balance_reservations WHERE reservation_id = ?
                """, String.class, completed.reservationId()));
        assertEquals(20, balances.readBalance(accountId).accountingBalance().intValue());
        assertEquals(20, balances.readBalance(accountId).availableBalance().intValue());
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE source = 'TRANSACTION_ENGINE' AND operation_id = ?
                  AND event_type IN ('TRANSACTION_OPERATION.INITIATED', 'TRANSACTION_OPERATION.PROCESSING',
                                     'TRANSACTION_OPERATION.COMPLETED')
                """, Integer.class, operation.operationId()));
        assertNull(completed.failureCode());
    }

    @Test
    void persistedCompletionIsAuthoritativeWhenTheClientRetriesTheSameRequest() {
        FinancialOperationCommand command = command("engine-ambiguous-replay-" + UUID.randomUUID(),
                new BigDecimal("5.00"), true);
        FinancialOperationRecord initiated = operations.initiate(command);
        FinancialOperationRecord committed = operations.execute(initiated.operationId(), this::postAndCapture);

        // The returned acknowledgement is deliberately ignored; the database state is re-read instead.
        FinancialOperationRecord persisted = operations.get(initiated.operationId());
        FinancialOperationRecord replay = operations.initiate(command);

        assertEquals(FinancialOperationStatus.COMPLETED, persisted.status());
        assertEquals(committed.operationId(), persisted.operationId());
        assertEquals(committed.operationId(), replay.operationId());
        assertEquals(FinancialOperationStatus.COMPLETED, replay.status());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE entry_id = ? AND status = 'POSTED'
                """, Integer.class, committed.ledgerEntryId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ? AND status = 'CAPTURED'
                """, Integer.class, initiated.operationId()));
        assertEquals(20, balances.readBalance(accountId).availableBalance().intValue());
    }

    @Test
    void failedLocalWorkRollsBackLedgerAndReservationAndCanBeRecoveredAsANewLinkedOperation() {
        FinancialOperationCommand command = command("engine-fail-" + UUID.randomUUID(), new BigDecimal("4.00"), true);
        FinancialOperationRecord failedStart = operations.initiate(command);
        FinancialOperationRecord failed = operations.execute(failedStart.operationId(), context -> {
            postAndCapture(context);
            throw new IllegalStateException("private test data must not be recorded");
        });

        assertEquals(FinancialOperationStatus.FAILED, failed.status());
        assertEquals("OPERATION_EXECUTION_FAILED", failed.failureCode());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, failed.operationId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ? AND result_code LIKE '%private%'
                """, Integer.class, failed.operationId()));

        AtomicInteger retryCalls = new AtomicInteger();
        FinancialOperationRecord failedReplay = operations.execute(failed.operationId(), context -> {
            retryCalls.incrementAndGet();
            return postAndCapture(context);
        });
        assertEquals(failed.operationId(), failedReplay.operationId());
        assertEquals(FinancialOperationStatus.FAILED, failedReplay.status());
        assertEquals(0, retryCalls.get());

        FinancialOperationCommand recoveryCommand = withKey(command, "engine-recovery-" + UUID.randomUUID());
        FinancialOperationRecord recovery = operations.initiateRecovery(failed.operationId(), recoveryCommand);
        assertEquals(failed.operationId(), recovery.recoveryOfOperationId());
        FinancialOperationRecord completed = operations.execute(recovery.operationId(), this::postAndCapture);
        assertEquals(FinancialOperationStatus.COMPLETED, completed.status());
        assertEquals(FinancialOperationStatus.FAILED, operations.get(failed.operationId()).status());
    }

    @Test
    void abruptWorkerFailureRollsBackAndAllowsDeterministicRetry() {
        FinancialOperationCommand request = command("engine-abrupt-failure-" + UUID.randomUUID(),
                new BigDecimal("4.00"), true);
        FinancialOperationRecord operation = operations.initiate(request);

        assertThrows(AssertionError.class, () -> operations.execute(operation.operationId(), context -> {
            postAndCapture(context);
            throw new AssertionError("simulated worker abort before commit");
        }));

        FinancialOperationRecord afterAbort = operations.get(operation.operationId());
        assertEquals(FinancialOperationStatus.INITIATED, afterAbort.status());
        assertNull(afterAbort.ledgerEntryId());
        assertNull(afterAbort.reservationId());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, operation.operationId()));

        FinancialOperationRecord replay = operations.initiate(request);
        assertEquals(operation.operationId(), replay.operationId());
        assertEquals(FinancialOperationStatus.INITIATED, replay.status());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations
                WHERE idempotency_key_hash = encode(sha256(?::bytea), 'hex')
                """, Integer.class, request.idempotencyKey().getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        FinancialOperationRecord retried = operations.execute(operation.operationId(), this::postAndCapture);
        assertEquals(FinancialOperationStatus.COMPLETED, retried.status());
        assertNotNull(retried.ledgerEntryId());
        assertNotNull(retried.reservationId());
    }

    @Test
    void failureRecordingDatabaseErrorLeavesOperationRetryableWithoutDuplicateEffects() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-failure-recording-outage-" + UUID.randomUUID(), new BigDecimal("4.00"), true));
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION tx_engine_reject_failed_update_fn()
                RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.status = 'FAILED' THEN
                        RAISE EXCEPTION 'forced failure-state persistence outage' USING ERRCODE = 'P0001';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER tx_engine_reject_failed_update
                BEFORE UPDATE ON transaction_engine_operations
                FOR EACH ROW EXECUTE FUNCTION tx_engine_reject_failed_update_fn()
                """);

        try {
            assertThrows(DataAccessException.class, () -> operations.execute(operation.operationId(), context -> {
                postAndCapture(context);
                throw new IllegalStateException("deterministic failure before failure-state persistence");
            }));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS tx_engine_reject_failed_update ON transaction_engine_operations");
            jdbc.execute("DROP FUNCTION IF EXISTS tx_engine_reject_failed_update_fn()");
        }

        FinancialOperationRecord retryable = operations.get(operation.operationId());
        assertEquals(FinancialOperationStatus.INITIATED, retryable.status());
        assertNull(retryable.ledgerEntryId());
        assertNull(retryable.reservationId());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, operation.operationId()));

        FinancialOperationRecord completed = operations.execute(operation.operationId(), this::postAndCapture);
        assertEquals(FinancialOperationStatus.COMPLETED, completed.status());
        assertNotNull(completed.ledgerEntryId());
        assertNotNull(completed.reservationId());
    }

    @Test
    void competingFundedOperationsCannotSpendTheSameAvailableBalanceTwice() throws Exception {
        FinancialOperationRecord first = operations.initiate(
                command("engine-funds-race-first-" + UUID.randomUUID(), new BigDecimal("15.00"), true));
        FinancialOperationRecord second = operations.initiate(
                command("engine-funds-race-second-" + UUID.randomUUID(), new BigDecimal("15.00"), true));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        FinancialOperationRecord firstResult;
        FinancialOperationRecord secondResult;

        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstAttempt = executor.submit(() -> concurrentExecute(first.operationId(), this::postAndCapture,
                    ready, start));
            var secondAttempt = executor.submit(() -> concurrentExecute(second.operationId(), this::postAndCapture,
                    ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            firstResult = firstAttempt.get(15, TimeUnit.SECONDS);
            secondResult = secondAttempt.get(15, TimeUnit.SECONDS);

            assertEquals(1, List.of(firstResult, secondResult).stream()
                    .filter(result -> result.status() == FinancialOperationStatus.COMPLETED).count());
            assertEquals(1, List.of(firstResult, secondResult).stream()
                    .filter(result -> result.status() == FinancialOperationStatus.FAILED).count());
        }

        FinancialOperationRecord completed = firstResult.status() == FinancialOperationStatus.COMPLETED
                ? firstResult : secondResult;
        FinancialOperationRecord failed = firstResult.status() == FinancialOperationStatus.FAILED
                ? firstResult : secondResult;
        assertEquals(FinancialOperationStatus.COMPLETED, completed.status());
        assertEquals(FinancialOperationStatus.FAILED, failed.status());
        assertNotNull(completed.ledgerEntryId());
        assertNotNull(completed.reservationId());
        assertNull(failed.ledgerEntryId());
        assertNull(failed.reservationId());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE entry_id = ? AND status = 'POSTED' AND source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ?
                """, Integer.class, completed.ledgerEntryId(), accountId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements WHERE ledger_entry_id = ?
                """, Integer.class, completed.ledgerEntryId()));
        assertEquals("CAPTURED", jdbc.queryForObject("""
                SELECT status FROM customer_account_balance_reservations WHERE reservation_id = ?
                """, String.class, completed.reservationId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, failed.operationId()));
        assertEquals(10, balances.readBalance(accountId).availableBalance().intValue());
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type IN ('TRANSACTION_OPERATION.INITIATED',
                                     'TRANSACTION_OPERATION.PROCESSING',
                                     'TRANSACTION_OPERATION.COMPLETED')
                """, Integer.class, completed.operationId()));
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type IN ('TRANSACTION_OPERATION.INITIATED',
                                     'TRANSACTION_OPERATION.PROCESSING',
                                     'TRANSACTION_OPERATION.FAILED')
                """, Integer.class, failed.operationId()));
    }

    @Test
    void failureAfterCaptureRollsBackOperationLedgerMovementReservationAndCompletionAudit() {
        FinancialOperationRecord started = operations.initiate(
                command("engine-capture-failure-" + UUID.randomUUID(), new BigDecimal("5.00"), true));

        FinancialOperationRecord failed = operations.execute(started.operationId(), context -> {
            postAndCapture(context);
            throw new IllegalStateException("deterministic failure after capture");
        });

        assertEquals(FinancialOperationStatus.FAILED, failed.status());
        assertEquals("OPERATION_EXECUTION_FAILED", failed.failureCode());
        assertNull(failed.ledgerEntryId());
        assertNull(failed.reservationId());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE e.source_code = 'CUSTOMER_ACCOUNT' AND e.source_id = ? AND e.reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, failed.operationId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type = 'TRANSACTION_OPERATION.COMPLETED'
                """, Integer.class, failed.operationId()));
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type IN ('TRANSACTION_OPERATION.INITIATED',
                                     'TRANSACTION_OPERATION.PROCESSING',
                                     'TRANSACTION_OPERATION.FAILED')
                """, Integer.class, failed.operationId()));
        assertEquals(25, balances.readBalance(accountId).availableBalance().intValue());
    }

    @Test
    void concurrentRecoveryAttemptsCreateAtMostOneLinkedRecovery() throws Exception {
        FinancialOperationRecord failed = failedOperationForRecoveryEquivalence();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> concurrentRecoveryAttempt(failed, ready, start));
            var second = executor.submit(() -> concurrentRecoveryAttempt(failed, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<String> results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter("SUCCESS"::equals).count());
            assertEquals(1, results.stream()
                    .filter("TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT"::equals).count());
        }

        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations
                WHERE recovery_of_operation_id = ?
                """, Integer.class, failed.operationId()));
        UUID recoveryId = jdbc.queryForObject("""
                SELECT operation_id FROM transaction_engine_operations
                WHERE recovery_of_operation_id = ?
                """, UUID.class, failed.operationId());
        FinancialOperationRecord recovery = operations.get(recoveryId);
        assertEquals(FinancialOperationStatus.INITIATED, recovery.status());
        assertEquals(FinancialOperationStatus.FAILED, operations.get(failed.operationId()).status());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
    }

    @Test
    void databaseRejectsRecoveryWithDifferentReferenceType() {
        FinancialOperationRecord failed = failedOperationForRecoveryEquivalence();

        assertRecoveryInsertRejected(failed, "DIFFERENT_REFERENCE", failed.referenceId(), true);
    }

    @Test
    void databaseRejectsRecoveryWithDifferentReferenceId() {
        FinancialOperationRecord failed = failedOperationForRecoveryEquivalence();

        assertRecoveryInsertRejected(failed, failed.referenceType(), UUID.randomUUID(), true);
    }

    @Test
    void databaseRejectsRecoveryWithDifferentAvailableFundsRequirement() {
        FinancialOperationRecord failed = failedOperationForRecoveryEquivalence();

        assertRecoveryInsertRejected(failed, failed.referenceType(), failed.referenceId(), false);
    }

    @Test
    void concurrentExecutionRunsWorkOnceAndReturnsOnePostedEntry() throws Exception {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-race-" + UUID.randomUUID(), new BigDecimal("1.00"), false));
        AtomicInteger workCount = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var work = (com.example.platform.transactionengine.application.FinancialOperationWork) context -> {
                workCount.incrementAndGet();
                try {
                    Thread.sleep(150);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("test interrupted");
                }
                return postLedgerOnly(context);
            };
            var first = executor.submit(() -> concurrentExecute(operation.operationId(), work, ready, start));
            var second = executor.submit(() -> concurrentExecute(operation.operationId(), work, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            FinancialOperationRecord left = first.get(15, TimeUnit.SECONDS);
            FinancialOperationRecord right = second.get(15, TimeUnit.SECONDS);
            assertEquals(FinancialOperationStatus.COMPLETED, left.status());
            assertEquals(left.operationId(), right.operationId());
            assertEquals(left.ledgerEntryId(), right.ledgerEntryId());
        }
        assertEquals(1, workCount.get());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations WHERE operation_id = ? AND status = 'COMPLETED'
                """, Integer.class, operation.operationId()));
    }

    @Test
    void insufficientAvailableBalanceFailsBeforeCallingOperationWork() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-insufficient-" + UUID.randomUUID(), new BigDecimal("50.00"), true));
        AtomicInteger calls = new AtomicInteger();
        FinancialOperationRecord failed = operations.execute(operation.operationId(), context -> {
            calls.incrementAndGet();
            return postAndCapture(context);
        });
        assertEquals(FinancialOperationStatus.FAILED, failed.status());
        assertEquals(0, calls.get());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, accountId));
    }

    @Test
    void ledgerReversalMovesCompletedOperationToReversedInSameTransaction() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-reverse-" + UUID.randomUUID(), new BigDecimal("2.00"), true));
        FinancialOperationRecord completed = operations.execute(operation.operationId(), this::postAndCapture);
        setActor(platformId);
        journals.reversePostedEntry(completed.ledgerEntryId(), "TEST_REVERSAL", "engine-reversal-" + UUID.randomUUID());
        FinancialOperationRecord reversed = operations.get(operation.operationId());
        assertEquals(FinancialOperationStatus.REVERSED, reversed.status());
        assertNotNull(reversed.reversalEntryId());
        assertEquals("CAPTURED", jdbc.queryForObject("""
                SELECT status FROM customer_account_balance_reservations WHERE reservation_id = ?
                """, String.class, completed.reservationId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type = 'TRANSACTION_OPERATION.REVERSED' AND outcome = 'SUCCESS'
                """, Integer.class, operation.operationId()));
    }

    @Test
    void missingBalancePermissionDoesNotChangeOperationStateOrRunWork() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-balance-auth-" + UUID.randomUUID(), new BigDecimal("1.00"), false));
        UUID processorId = actor(Set.of("transaction:operations:process", "privacy:data:access:confidential"));
        setActor(processorId);
        AtomicInteger calls = new AtomicInteger();
        assertThrows(AccessDeniedException.class, () -> operations.execute(operation.operationId(), context -> {
            calls.incrementAndGet();
            return postLedgerOnly(context);
        }));
        assertEquals(0, calls.get());
        assertEquals("INITIATED", jdbc.queryForObject("""
                SELECT status FROM transaction_engine_operations WHERE operation_id = ?
                """, String.class, operation.operationId()));
    }

    @Test
    void transactionOperationRequiresBothDomainAndPrivacyAuthorities() {
        FinancialOperationRecord operation = operations.initiate(
                command("engine-auth-" + UUID.randomUUID(), new BigDecimal("1.00"), false));
        UUID unauthorizedId = actor(Set.of("identity:read", "privacy:data:access:confidential"));
        setActor(unauthorizedId);
        assertThrows(AccessDeniedException.class, () -> operations.get(operation.operationId()));
    }

    private FinancialOperationResult postAndCapture(FinancialOperationContext context) {
        FinancialOperationRecord operation = context.operation();
        var reservation = balances.createReservation(operation.customerAccountId(), operation.amount(),
                operation.currencyCode(), "ENGINE_TEST_HOLD", "TRANSACTION_ENGINE", operation.operationId(), null,
                "engine-hold-" + operation.operationId());
        var entry = postDebit(operation.customerAccountId(), operation.amount(),
                "engine-journal-" + operation.operationId());
        balances.captureReservation(reservation.reservationId(), entry.entryId(), "ENGINE_TEST_CAPTURE",
                "engine-capture-" + operation.operationId());
        return new FinancialOperationResult(entry.entryId(), reservation.reservationId(), "OPERATION_COMPLETED");
    }

    private FinancialOperationResult postLedgerOnly(FinancialOperationContext context) {
        var entry = postDebit(context.operation().customerAccountId(), context.operation().amount(),
                "engine-journal-" + context.operation().operationId());
        return new FinancialOperationResult(entry.entryId(), null, "OPERATION_COMPLETED");
    }

    private com.example.platform.ledger.domain.LedgerEntryRecord postDebit(
            UUID customerAccountId, BigDecimal amount, String idempotencyKey) {
        return journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", customerAccountId,
                "TX_ENGINE_EXEC", List.of(
                        new JournalLineDraft(controlAccountId, LedgerLineSide.DEBIT, amount, "TX_ENGINE_EXEC"),
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.CREDIT, amount, "TX_ENGINE_EXEC"))),
                idempotencyKey);
    }

    private FinancialOperationRecord concurrentExecute(UUID operationId,
            com.example.platform.transactionengine.application.FinancialOperationWork work,
            CountDownLatch ready, CountDownLatch start) throws Exception {
        setActor(platformId);
        ready.countDown();
        try {
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("concurrent test start timed out");
            }
            return operations.execute(operationId, work);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String concurrentRecoveryAttempt(FinancialOperationRecord failed,
            CountDownLatch ready, CountDownLatch start) throws Exception {
        setActor(platformId);
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("concurrent recovery test start timed out");
        }
        try {
            FinancialOperationCommand recoveryCommand = new FinancialOperationCommand(
                    failed.operationType(), failed.sourceType(), failed.sourceId(), failed.referenceType(),
                    failed.referenceId(), failed.customerAccountId(), failed.amount(), failed.currencyCode(),
                    failed.requiresAvailableFunds(), failed.requestFingerprint(),
                    "engine-recovery-race-key-" + UUID.randomUUID());
            operations.initiateRecovery(failed.operationId(), recoveryCommand);
            return "SUCCESS";
        } catch (FinancialOperationException exception) {
            return exception.errorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private FinancialOperationCommand command(String key, BigDecimal amount, boolean requiresFunds) {
        return new FinancialOperationCommand("SYNTHETIC_INTERNAL_OPERATION", "TEST_REQUEST", UUID.randomUUID(),
                "TEST_REFERENCE", UUID.randomUUID(), accountId, amount, CURRENCY, requiresFunds,
                "a".repeat(64), key);
    }

    private FinancialOperationCommand withKey(FinancialOperationCommand command, String newKey) {
        return new FinancialOperationCommand(command.operationType(), command.sourceType(), command.sourceId(),
                command.referenceType(), command.referenceId(), command.customerAccountId(), command.amount(),
                command.currencyCode(), command.requiresAvailableFunds(), command.requestFingerprint(), newKey);
    }

    private FinancialOperationRecord failedOperationForRecoveryEquivalence() {
        FinancialOperationRecord started = operations.initiate(
                command("engine-recovery-equivalence-" + UUID.randomUUID(), new BigDecimal("1.00"), true));
        return operations.execute(started.operationId(), context -> {
            throw new IllegalStateException("expected recovery-equivalence failure");
        });
    }

    private void assertRecoveryInsertRejected(FinancialOperationRecord failed, String referenceType,
            UUID referenceId, boolean requiresAvailableFunds) {
        UUID recoveryId = UUID.randomUUID();
        String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
        String requestHash = "d".repeat(64);

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO transaction_engine_operations(
                    operation_id, operation_type, status, source_type, source_id, reference_type, reference_id,
                    recovery_of_operation_id, customer_account_id, amount, currency_code, requires_available_funds,
                    request_fingerprint, idempotency_key_hash, request_hash, created_by_user_id, attempt_count,
                    created_at, updated_at)
                VALUES (?, ?, 'INITIATED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, recoveryId, failed.operationType(), failed.sourceType(), failed.sourceId(), referenceType,
                referenceId, failed.operationId(), failed.customerAccountId(), failed.amount(), failed.currencyCode(),
                requiresAvailableFunds, failed.requestFingerprint(), hash, requestHash, platformId));

        assertEquals(FinancialOperationStatus.FAILED, operations.get(failed.operationId()).status());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations WHERE operation_id = ?
                """, Integer.class, recoveryId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries WHERE source_code = 'CUSTOMER_ACCOUNT'
                  AND source_id = ? AND reason_code = 'TX_ENGINE_EXEC'
                """, Integer.class, failed.customerAccountId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'TRANSACTION_ENGINE' AND source_id = ?
                """, Integer.class, recoveryId));
    }

    private UUID createIndividualProfile(UUID userId) {
        IdentityUser owner = users.findById(userId).orElseThrow();
        return profiles.saveAndFlush(CustomerProfile.individual(owner, "Synthetic", "Transaction Holder")).getId();
    }

    private UUID createActiveProduct(UUID actorId, String code) {
        UUID productId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_products(
                    product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'CURRENT_ACCOUNT', 'Transaction product', 'منتج معاملات', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, productId, code, actorId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)",
                productId, CURRENCY);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", productId);
        return productId;
    }

    private UUID createWorkflow(UUID userId, String policyCode, UUID resourceId, String reasonCode) {
        setActor(userId);
        return workflows.create(new CreateWorkflowRequest(policyCode, resourceId, null, reasonCode, 60)).requestId();
    }

    private void insertVerifiedKycCase(UUID profileId, UUID userId) {
        UUID caseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kyc_cases(id, customer_profile_id, applicant_user_id, status)
                VALUES (?, ?, ?, 'APPROVED')
                """, caseId, profileId, userId);
        jdbc.update("""
                INSERT INTO kyc_documents(id, case_id, document_type_code, version, storage_key,
                    detected_mime_type, file_size_bytes, sha256_hex, status, uploaded_by_user_id)
                VALUES (?, ?, 'PASSPORT', 1, ?, 'application/pdf', 32, ?, 'VERIFIED', ?)
                """, documentId, caseId, documentId + ".bin", "b".repeat(64), userId);
    }

    private void postFunding(UUID customerAccountId, BigDecimal amount, String idempotencyKey) {
        journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", customerAccountId,
                "TX_ENGINE_FUNDING", List.of(
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.DEBIT, amount, "TX_ENGINE_FUNDING"),
                        new JournalLineDraft(controlAccountId, LedgerLineSide.CREDIT, amount, "TX_ENGINE_FUNDING"))),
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
        IdentityPrincipal principal = userDetails.loadPrincipalById(userId);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }
}
