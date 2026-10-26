package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.deposit.application.TermDepositLiabilityAccountService;
import com.example.platform.deposit.application.TermDepositService;
import com.example.platform.deposit.domain.TermDepositRecord;
import com.example.platform.deposit.persistence.TermDepositRepository;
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
import com.example.platform.transfer.application.InternalTransferCommand;
import com.example.platform.transfer.application.InternalTransferService;
import com.example.platform.transfer.domain.InternalTransferRecord;
import com.example.platform.transfer.domain.InternalTransferStatus;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@Import(CommitAcknowledgementFaultConfiguration.class)
class InternalTransferIntegrationTests {
    private static final String CURRENCY = "EGP";
    private static final String CONTROL_CODE = "TEST_TRANSFER_CUSTOMER_CONTROL";
    private static final String OFFSET_CODE = "TEST_TRANSFER_OFFSET";
    private static final Set<String> OWNER_AUTHORITIES = Set.of(
            "workflow:requests:create", "accounts:open", "accounts:activate", "customer:create:own",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            "accounts:approve", "accounts:activate", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive");
    private static final Set<String> PLATFORM_AUTHORITIES = Set.of(
            "transaction:transfers:create", "transaction:transfers:create:any",
            "transaction:transfers:read:any", "accounts:balance:read:any",
            "accounts:balance:reserve:any", "accounts:balance:reservation:capture:any",
            "accounts:ledger-mappings:manage", "accounts:approve", "accounts:activate",
            "customer:create:own", "privacy:data:access:confidential", "privacy:data:access:highly_sensitive",
            "ledger:currency:policy:manage", "ledger:accounts:manage", "ledger:accounts:read",
            "ledger:entries:create", "ledger:entries:post");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileRepository profiles;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private CustomerAccountLedgerMappingService mappings;
    @Autowired private WorkflowService workflows;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private LedgerAccountService ledgerAccounts;
    @Autowired private LedgerJournalService journals;
    @SpyBean private LedgerJournalService journalSpy;
    @Autowired private com.example.platform.balance.application.CustomerAccountBalanceService balances;
    @Autowired private InternalTransferService transfers;
    @Autowired private CommitAcknowledgementFaultTransactionManager commitFaultManager;
    @Autowired private TermDepositRepository termDeposits;
    @Autowired private TermDepositService termDepositService;
    @Autowired private TermDepositLiabilityAccountService termDepositLiabilityAccounts;

    private UUID platformId;
    private UUID ownerId;
    private UUID approverId;
    private UUID sourceAccountId;
    private UUID destinationAccountId;
    private UUID controlAccountId;
    private UUID offsetAccountId;
    private UUID productId;

    @BeforeEach
    void prepareAccounts() {
        SecurityContextHolder.clearContext();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'CONFIDENTIAL', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT'
                """);
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'HIGHLY_SENSITIVE', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT_BALANCE'
                """);
        platformId = actor(PLATFORM_AUTHORITIES);
        setActor(platformId);
        currencies.configure(CURRENCY, 2, RoundingMode.HALF_UP);
        productId = createActiveProduct(platformId,
                "TEST_TRANSFER_PRODUCT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase());
        controlAccountId = findOrCreateLedgerAccount(CONTROL_CODE, LedgerAccountType.LIABILITY,
                "Synthetic transfer customer control", "حساب تحكم تحويلات اصطناعي");
        offsetAccountId = findOrCreateLedgerAccount(OFFSET_CODE, LedgerAccountType.ASSET,
                "Synthetic transfer offset", "حساب مقابل للتحويلات الاصطناعية");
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

        ownerId = actor(OWNER_AUTHORITIES);
        approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId, "Transfer Holder");
        insertVerifiedKycCase(profileId, ownerId);
        sourceAccountId = openActiveAccount(profileId);
        destinationAccountId = openActiveAccount(profileId);
        setActor(platformId);
        postFunding(sourceAccountId, new BigDecimal("25.00"), "transfer-funding-" + UUID.randomUUID());
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void twentyConcurrentTransfersNeverMoveMoreThanTheAvailableSourceFunds() throws Exception {
        CountDownLatch ready = new CountDownLatch(20);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            List<Future<InternalTransferRecord>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String key = "transfer-funds-race-" + UUID.randomUUID();
                futures.add(executor.submit(() -> createConcurrently(
                        new InternalTransferCommand(sourceAccountId, destinationAccountId,
                                new BigDecimal("5.00"), CURRENCY, key), ready, start)));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<InternalTransferRecord> results = new ArrayList<>();
            for (Future<InternalTransferRecord> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            assertEquals(5, results.stream().filter(r -> r.status() == InternalTransferStatus.COMPLETED).count());
            assertEquals(15, results.stream().filter(r -> r.status() == InternalTransferStatus.FAILED).count());
        } finally {
            start.countDown();
        }

        setActor(platformId);
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance().compareTo(BigDecimal.ZERO));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(new BigDecimal("25.00")));
        assertEquals(5, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers WHERE status = 'COMPLETED'
                  AND source_account_id = ? AND destination_account_id = ?
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(15, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers WHERE status = 'FAILED'
                  AND source_account_id = ? AND destination_account_id = ?
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(5, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE account_id = ? AND source_type = 'INTERNAL_TRANSFER' AND status = 'CAPTURED'
                """, Integer.class, sourceAccountId));
        assertEquals(10, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id IN (?, ?) AND e.reason_code = 'INTERNAL_TRANSFER'
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(5, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'TRANSFER.COMPLETED'
                  AND subject_id IN (SELECT transfer_id FROM internal_transfers
                    WHERE source_account_id = ? AND destination_account_id = ?)
                """, Integer.class, sourceAccountId, destinationAccountId));
    }

    @Test
    void concurrentTransfersInOppositeDirectionsCompleteWithoutDeadlocksOrBalanceDrift() throws Exception {
        setActor(platformId);
        postFunding(destinationAccountId, new BigDecimal("25.00"), "transfer-reverse-funding-" + UUID.randomUUID());

        CountDownLatch ready = new CountDownLatch(10);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(10)) {
            List<Future<InternalTransferRecord>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                boolean forward = i % 2 == 0;
                UUID source = forward ? sourceAccountId : destinationAccountId;
                UUID destination = forward ? destinationAccountId : sourceAccountId;
                String key = "transfer-opposing-race-" + UUID.randomUUID();
                futures.add(executor.submit(() -> createConcurrently(new InternalTransferCommand(
                        source, destination, new BigDecimal("1.00"), CURRENCY, key), ready, start)));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<InternalTransferRecord> future : futures) {
                assertEquals(InternalTransferStatus.COMPLETED, future.get(60, TimeUnit.SECONDS).status());
            }
        } finally {
            start.countDown();
        }

        setActor(platformId);
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance()
                .compareTo(new BigDecimal("25.00")));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(new BigDecimal("25.00")));
        assertEquals(10, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers
                WHERE status = 'COMPLETED' AND amount = 1.00
                  AND ((source_account_id = ? AND destination_account_id = ?)
                    OR (source_account_id = ? AND destination_account_id = ?))
                """, Integer.class, sourceAccountId, destinationAccountId, destinationAccountId, sourceAccountId));
        assertEquals(20, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id IN (?, ?) AND e.reason_code = 'INTERNAL_TRANSFER'
                """, Integer.class, sourceAccountId, destinationAccountId));
    }

    @Test
    void insufficientFundsFailAtomicallyWithoutLeavingPartialLedgerWork() {
        setActor(platformId);
        InternalTransferRecord failed = transfers.create(new InternalTransferCommand(
                sourceAccountId, destinationAccountId, new BigDecimal("30.00"), CURRENCY,
                "transfer-insufficient-" + UUID.randomUUID()));

        assertEquals(InternalTransferStatus.FAILED, failed.status());
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'INTERNAL_TRANSFER' AND source_id = ?
                """, Integer.class, failed.transferId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE reason_code = 'INTERNAL_TRANSFER' AND source_id = ?
                """, Integer.class, sourceAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance()
                .compareTo(new BigDecimal("25.00")));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(BigDecimal.ZERO));
    }

    @Test
    void failureAfterDestinationPostingRollsBackBothLedgerLegsAndDoesNotRetryAutomatically() {
        setActor(platformId);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("injected failure after destination posting");
        }).when(journalSpy).createAndPostInternal(any(JournalDraft.class), anyString(), any(UUID.class), eq(false));

        InternalTransferCommand command = new InternalTransferCommand(sourceAccountId, destinationAccountId,
                new BigDecimal("5.00"), CURRENCY, "transfer-rollback-" + UUID.randomUUID());
        InternalTransferRecord result = transfers.create(command);
        assertEquals(InternalTransferStatus.INITIATED, result.status());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers
                WHERE source_account_id = ? AND destination_account_id = ? AND status = 'INITIATED'
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE source_type = 'INTERNAL_TRANSFER' AND source_id = ?
                """, Integer.class, result.transferId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE reason_code = 'INTERNAL_TRANSFER' AND source_id IN (?, ?)
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance()
                .compareTo(new BigDecimal("25.00")));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(BigDecimal.ZERO));
    }

    @Test
    void lostCommitAcknowledgementReturnsCommittedTransferAndReplayDoesNotDuplicateIt() {
        setActor(platformId);
        InternalTransferCommand command = new InternalTransferCommand(sourceAccountId, destinationAccountId,
                new BigDecimal("5.00"), CURRENCY, "transfer-commit-ack-" + UUID.randomUUID());
        commitFaultManager.arm(() -> {
            Integer committed = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM internal_transfers
                    WHERE source_account_id = ? AND destination_account_id = ?
                      AND amount = 5.00 AND status = 'COMPLETED'
                    """, Integer.class, sourceAccountId, destinationAccountId);
            return committed != null && committed == 1;
        });

        InternalTransferRecord first = transfers.create(command);
        assertEquals(InternalTransferStatus.COMPLETED, first.status());

        InternalTransferRecord replay = transfers.create(command);
        assertEquals(InternalTransferStatus.COMPLETED, replay.status());
        assertEquals(first.transferId(), replay.transferId());
        assertEquals(first.debitLedgerEntryId(), replay.debitLedgerEntryId());
        assertEquals(first.creditLedgerEntryId(), replay.creditLedgerEntryId());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers
                WHERE source_account_id = ? AND destination_account_id = ? AND status = 'COMPLETED'
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE reason_code = 'INTERNAL_TRANSFER' AND source_id IN (?, ?)
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance()
                .compareTo(new BigDecimal("20.00")));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(new BigDecimal("5.00")));
    }

    @Test
    void concurrentMaturityWorkersSkipRowsLockedByAnotherWorker() throws Exception {
        List<UUID> dueDepositIds = insertDueDepositFixtures(3);
        CountDownLatch firstWorkerLocked = new CountDownLatch(1);
        CountDownLatch releaseFirstWorker = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<List<UUID>> firstWorker = executor.submit(() -> new TransactionTemplate(commitFaultManager).execute(status -> {
                List<UUID> claimed = termDeposits.lockDueActive(1).stream()
                        .map(TermDepositRecord::depositId).toList();
                firstWorkerLocked.countDown();
                try {
                    if (!releaseFirstWorker.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to release first maturity worker");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Maturity worker interrupted", exception);
                }
                return claimed;
            }));

            assertTrue(firstWorkerLocked.await(10, TimeUnit.SECONDS));
            Future<List<UUID>> secondWorker = executor.submit(() -> new TransactionTemplate(commitFaultManager)
                    .execute(status -> termDeposits.lockDueActive(1).stream()
                            .map(TermDepositRecord::depositId).toList()));
            List<UUID> secondClaim = secondWorker.get(10, TimeUnit.SECONDS);
            releaseFirstWorker.countDown();
            List<UUID> firstClaim = firstWorker.get(10, TimeUnit.SECONDS);

            assertEquals(1, firstClaim.size());
            assertEquals(1, secondClaim.size());
            assertTrue(!firstClaim.getFirst().equals(secondClaim.getFirst()),
                    "A second worker must skip the due row locked by the first worker");
            assertTrue(dueDepositIds.containsAll(firstClaim));
            assertTrue(dueDepositIds.containsAll(secondClaim));
        } finally {
            releaseFirstWorker.countDown();
        }
    }

    @Test
    void maturitySchedulerPostsPrincipalAndInterestOnceAndCreditsCustomerBalance() {
        UUID depositId = createFundedDueDeposit();
        UUID liabilityAccountId = jdbc.queryForObject("SELECT account_id FROM ledger_accounts WHERE account_code = ?",
                UUID.class, "TERM.DEPOSITS." + CURRENCY);

        assertEquals(0, balances.readBalance(sourceAccountId).accountingBalance()
                .compareTo(new BigDecimal("15.00")));
        assertEquals(1, termDepositService.settleDueDeposits(platformId, 10));

        TermDepositRecord matured = termDeposits.findById(depositId).orElseThrow();
        assertEquals(com.example.platform.deposit.domain.TermDepositStatus.MATURED, matured.status());
        assertEquals(0, balances.readBalance(sourceAccountId).accountingBalance()
                .compareTo(new BigDecimal("25.04")));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TERM_DEPOSIT_MATURITY'
                """, Integer.class, sourceAccountId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND e.reason_code = 'TERM_DEPOSIT_MATURITY'
                """, Integer.class, sourceAccountId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                WHERE e.reason_code = 'TERM_DEPOSIT_MATURITY' AND l.account_id = ?
                  AND l.side = 'DEBIT' AND l.amount = 10.00
                """, Integer.class, liabilityAccountId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                JOIN ledger_accounts a ON a.account_id = l.account_id
                WHERE e.reason_code = 'TERM_DEPOSIT_MATURITY' AND a.account_code = ?
                  AND l.side = 'DEBIT' AND l.amount = 0.04
                """, Integer.class, "TERM.INTEREST.EXPENSE." + CURRENCY));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                WHERE e.reason_code = 'TERM_DEPOSIT_MATURITY' AND l.account_id = ?
                  AND l.side = 'CREDIT' AND l.amount = 10.04
                """, Integer.class, controlAccountId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events
                WHERE event_type = 'TERM_DEPOSIT.MATURED' AND subject_id = ?
                """, Integer.class, depositId));

        assertEquals(0, termDepositService.settleDueDeposits(platformId, 10));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TERM_DEPOSIT_MATURITY'
                """, Integer.class, sourceAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).accountingBalance()
                .compareTo(new BigDecimal("25.04")));
    }

    @Test
    void concurrentSchedulerRunsSettleOneDueDepositExactlyOnce() throws Exception {
        UUID depositId = createFundedDueDeposit();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int worker = 0; worker < 2; worker++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Maturity scheduler race start timed out");
                    }
                    return termDepositService.settleDueDeposits(platformId, 1);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int settledTotal = results.get(0).get(30, TimeUnit.SECONDS)
                    + results.get(1).get(30, TimeUnit.SECONDS);
            assertEquals(1, settledTotal);
        } finally {
            start.countDown();
        }

        assertEquals(com.example.platform.deposit.domain.TermDepositStatus.MATURED,
                termDeposits.findById(depositId).orElseThrow().status());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ? AND reason_code = 'TERM_DEPOSIT_MATURITY'
                """, Integer.class, sourceAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).accountingBalance()
                .compareTo(new BigDecimal("25.04")));
    }

    @Test
    void replayingSameIdempotencyKeyReturnsCompletedTransferWithoutDuplicateLedgerWork() {
        setActor(platformId);
        InternalTransferCommand command = new InternalTransferCommand(sourceAccountId, destinationAccountId,
                new BigDecimal("5.00"), CURRENCY, "transfer-replay-" + UUID.randomUUID());
        InternalTransferRecord first = transfers.create(command);
        InternalTransferRecord replay = transfers.create(command);

        assertEquals(InternalTransferStatus.COMPLETED, first.status());
        assertEquals(first.transferId(), replay.transferId());
        assertEquals(first.debitLedgerEntryId(), replay.debitLedgerEntryId());
        assertEquals(first.creditLedgerEntryId(), replay.creditLedgerEntryId());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM internal_transfers
                WHERE source_account_id = ? AND destination_account_id = ?
                """, Integer.class, sourceAccountId, destinationAccountId));
        assertEquals(0, balances.readBalance(sourceAccountId).availableBalance()
                .compareTo(new BigDecimal("20.00")));
        assertEquals(0, balances.readBalance(destinationAccountId).availableBalance()
                .compareTo(new BigDecimal("5.00")));
    }

    private InternalTransferRecord createConcurrently(InternalTransferCommand command,
            CountDownLatch ready, CountDownLatch start) throws Exception {
        setActor(platformId);
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("transfer concurrency test start timed out");
            }
            return transfers.create(command);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID openActiveAccount(UUID profileId) {
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = customerAccounts.open(profileId, productId, CURRENCY, openRequestId, "ACCOUNT_OPEN");
        UUID activationRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequestId, "ACTIVATION_APPROVED");
        setActor(platformId);
        customerAccounts.activate(account.accountId(), activationRequestId, "KYC_VERIFIED");
        return account.accountId();
    }

    private UUID createIndividualProfile(UUID userId, String holderName) {
        IdentityUser owner = users.findById(userId).orElseThrow();
        return profiles.saveAndFlush(CustomerProfile.individual(owner, "Synthetic", holderName)).getId();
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
                """, documentId, caseId, documentId + ".bin", "c".repeat(64), userId);
    }

    private void postFunding(UUID accountId, BigDecimal amount, String idempotencyKey) {
        journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", accountId,
                "TRANSFER_TEST_FUNDING", List.of(
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.DEBIT, amount, "TRANSFER_TEST_FUNDING"),
                        new JournalLineDraft(controlAccountId, LedgerLineSide.CREDIT, amount, "TRANSFER_TEST_FUNDING"))),
                idempotencyKey);
    }

    private List<UUID> insertDueDepositFixtures(int count) {
        UUID depositProductId = UUID.randomUUID();
        UUID rateVersionId = UUID.randomUUID();
        String productCode = "TEST_TERM_" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 12).toUpperCase();
        jdbc.update("""
                INSERT INTO account_products(product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'TERM_DEPOSIT', 'Maturity test product', 'منتج اختبار الاستحقاق', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, depositProductId, productCode, platformId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)",
                depositProductId, CURRENCY);
        jdbc.update("""
                INSERT INTO account_product_interest_rate_versions(rate_version_id, product_id, currency_code,
                    version_no, rate_type, annual_rate, day_count_basis, accrual_frequency, effective_from,
                    effective_to, created_by_user_id)
                VALUES (?, ?, ?, 1, 'FIXED', 0.05, 'ACTUAL_365', 'DAILY', CURRENT_DATE - 365, NULL, ?)
                """, rateVersionId, depositProductId, CURRENCY, platformId);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", depositProductId);

        List<UUID> depositIds = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            UUID depositId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO term_deposits(deposit_id, customer_account_id, owner_identity_user_id, rate_version_id,
                        principal_amount, annual_rate, day_count_basis, currency_code, term_days, start_date,
                        maturity_date, status, funding_state, idempotency_key_hash, request_hash, created_by_user_id)
                    VALUES (?, ?, ?, ?, 10.00, 0.05, 'ACTUAL_365', ?, 30, CURRENT_DATE - 31,
                        CURRENT_DATE - 1, 'ACTIVE', 'FUNDED', ?, ?, ?)
                    """, depositId, sourceAccountId, ownerId, rateVersionId, CURRENCY,
                    hashFixture(), hashFixture(), platformId);
            depositIds.add(depositId);
        }
        return depositIds;
    }

    private UUID createFundedDueDeposit() {
        UUID depositId = insertDueDepositFixtures(1).getFirst();
        UUID liabilityAccountId = termDepositLiabilityAccounts.getOrCreate(CURRENCY, platformId);
        setActor(platformId);
        BigDecimal principal = new BigDecimal("10.00");
        journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", sourceAccountId,
                "TERM_DEPOSIT_FUNDING", List.of(
                        new JournalLineDraft(controlAccountId, LedgerLineSide.DEBIT, principal, "TERM_DEPOSIT_FUNDING"),
                        new JournalLineDraft(liabilityAccountId, LedgerLineSide.CREDIT, principal, "TERM_DEPOSIT_FUNDING"))),
                "term-deposit-seed-" + UUID.randomUUID());
        return depositId;
    }

    private String hashFixture() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    private UUID createActiveProduct(UUID actorId, String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_products(product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'CURRENT_ACCOUNT', 'Transfer test product', 'منتج تحويل تجريبي', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, id, code, actorId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)", id, CURRENCY);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", id);
        return id;
    }

    private UUID findOrCreateLedgerAccount(String code, LedgerAccountType type, String nameEn, String nameAr) {
        List<UUID> found = jdbc.query("SELECT account_id FROM ledger_accounts WHERE account_code = ?",
                (rs, row) -> rs.getObject(1, UUID.class), code);
        if (!found.isEmpty()) return found.getFirst();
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
