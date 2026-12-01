package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.platform.reconciliation.application.FinancialReconciliationService;
import com.example.platform.reconciliation.domain.ReconciliationFinding;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import com.example.platform.reconciliation.persistence.ReconciliationRunHistoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class FinancialReconciliationIntegrationTests {

    @Autowired
    private FinancialReconciliationService service;

    @Autowired
    private ReconciliationRunHistoryRepository history;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void detectsGl001UnbalancedPostedEntry() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String entry = f.entry("POSTED", "TEST_SOURCE", null, null);
            f.line(entry, "DEBIT", "10.00", f.account("GLA"));
            String credit = f.line(entry, "CREDIT", "10.00", f.account("GLB"));
            assertBaselineHasNoCode(f, "GL_UNBALANCED_POSTED_ENTRY");
            f.updateNumeric("ledger_journal_lines", "line_id", credit, "amount", "9.00");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "GL-001", "GL_UNBALANCED_POSTED_ENTRY", entry);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsGl002CurrencyOrPrecisionMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String entry = f.entry("POSTED", "TEST_SOURCE", null, null);
            String line = f.line(entry, "DEBIT", "1.23", f.account("GLA"));
            f.line(entry, "CREDIT", "1.23", f.account("GLB"));
            assertBaselineHasNoCode(f, "GL_CURRENCY_OR_PRECISION_MISMATCH");
            f.updateNumeric("ledger_journal_lines", "line_id", line, "amount", "1.234");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "GL-002", "GL_CURRENCY_OR_PRECISION_MISMATCH", line);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsGl004ReversalInversionMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String original = f.entry("REVERSED", "TEST_SOURCE", null, null);
            String reversal = f.entry("POSTED", "LEDGER_REVERSAL", original, original);
            String account = f.account("GLREV");
            String offset = f.account("GLOFF");
            f.line(original, "DEBIT", "10.00", account);
            f.line(original, "CREDIT", "10.00", offset);
            String reversalLine = f.line(reversal, "CREDIT", "10.00", account);
            f.line(reversal, "DEBIT", "10.00", offset);
            assertBaselineHasNoCode(f, "GL_REVERSAL_LINK_OR_INVERSION_MISMATCH");
            f.updateText("ledger_journal_lines", "line_id", reversalLine, "side", "DEBIT");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "GL-004", "GL_REVERSAL_LINK_OR_INVERSION_MISMATCH", reversal);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsSubledger001OrphanMovement() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("ORPHAN");
            String entry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(entry, "DEBIT", "10.00", f.controlAccount);
            String movement = f.movement(account, entry, "USD", "DEBIT", "10.00");
            assertBaselineHasNoCode(f, "SUBLEDGER_ORPHAN_MOVEMENT");
            f.updateUuid("customer_account_ledger_movements", "movement_id", movement,
                    "ledger_entry_id", UUID.randomUUID().toString());
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "SUBLEDGER-001", "SUBLEDGER_ORPHAN_MOVEMENT", movement);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsSubledger002AccountMappingMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("SUBMAP");
            String entry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(entry, "DEBIT", "10.00", f.controlAccount);
            String movement = f.movement(account, entry, "USD", "DEBIT", "10.00");
            assertBaselineHasNoCode(f, "SUBLEDGER_ACCOUNT_MAPPING_MISMATCH");
            f.updateText("ledger_journal_entries", "entry_id", entry, "source_code", "WRONG_SOURCE");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "SUBLEDGER-002", "SUBLEDGER_ACCOUNT_MAPPING_MISMATCH", movement);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsSubledger003LineValueMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("SUBLINE");
            String entry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(entry, "DEBIT", "10.00", f.controlAccount);
            String movement = f.movement(account, entry, "USD", "DEBIT", "10.00");
            assertBaselineHasNoCode(f, "SUBLEDGER_LINE_VALUE_MISMATCH");
            f.updateNumeric("customer_account_ledger_movements", "movement_id", movement, "amount", "9.00");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "SUBLEDGER-003", "SUBLEDGER_LINE_VALUE_MISMATCH", movement);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsSubledger004ReversalLinkMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("SUBREV");
            String originalEntry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(originalEntry, "DEBIT", "10.00", f.controlAccount);
            String originalMovement = f.movement(account, originalEntry, "USD", "DEBIT", "10.00");
            String reversalEntry = f.entry("POSTED", "LEDGER_REVERSAL", originalEntry, originalEntry);
            f.line(reversalEntry, "CREDIT", "10.00", f.controlAccount);
            String reversalMovement = f.movement(account, reversalEntry, "USD", "CREDIT", "10.00");
            f.updateUuid("customer_account_ledger_movements", "movement_id", reversalMovement,
                    "reversal_of_movement_id", originalMovement);
            assertBaselineHasNoCode(f, "SUBLEDGER_REVERSAL_LINK_MISMATCH");
            f.updateText("ledger_journal_entries", "entry_id", reversalEntry, "source_code", "WRONG_SOURCE");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "SUBLEDGER-004", "SUBLEDGER_REVERSAL_LINK_MISMATCH", reversalMovement);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsSubledger005MissingMovement() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("SUBMISS");
            String entry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(entry, "DEBIT", "10.00", f.controlAccount);
            String movement = f.movement(account, entry, "USD", "DEBIT", "10.00");
            assertBaselineHasNoCode(f, "SUBLEDGER_MISSING_MOVEMENT");
            f.delete("customer_account_ledger_movements", "movement_id", movement);
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "SUBLEDGER-005", "SUBLEDGER_MISSING_MOVEMENT", entry);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsReservation002CapturePostingMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("RESCAP");
            String capture = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            String captureLine = f.line(capture, "DEBIT", "10.00", f.controlAccount);
            String captureMovement = f.movement(account, capture, "USD", "DEBIT", "10.00");
            String reservation = f.reservation(account, capture, "CAPTURED", "10.00", "TRANSACTION_ENGINE", UUID.randomUUID().toString());
            assertBaselineHasNoCode(f, "RESERVATION_CAPTURE_POSTING_MISMATCH");
            f.updateNumeric("ledger_journal_lines", "line_id", captureLine, "amount", "9.00");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "RESERVATION-002", "RESERVATION_CAPTURE_POSTING_MISMATCH", reservation);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsOperation002FinancialEffectMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("OPFX");
            String entry = f.entry("POSTED", "CUSTOMER_ACCOUNT", account, null);
            f.line(entry, "DEBIT", "10.00", f.controlAccount);
            f.movement(account, entry, "USD", "DEBIT", "10.00");
            String operation = f.operation("COMPLETED", account, entry, null, false, null, null, null);
            assertBaselineHasNoCode(f, "OPERATION_FINANCIAL_EFFECT_MISMATCH");
            f.updateText("ledger_journal_entries", "entry_id", entry, "source_code", "WRONG_SOURCE");
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "OPERATION-002", "OPERATION_FINANCIAL_EFFECT_MISMATCH", operation);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsOperation003FailedWithFinancialEffect() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("OPFAIL");
            String operation = f.operation("FAILED", account, null, null, false, null, null, null);
            assertBaselineHasNoCode(f, "OPERATION_FAILED_WITH_FINANCIAL_EFFECT");
            f.reservation(account, null, "ACTIVE", "10.00", "TRANSACTION_ENGINE", operation);
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "OPERATION-003", "OPERATION_FAILED_WITH_FINANCIAL_EFFECT", operation);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsOperation004RecoveryEquivalenceMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("OPREC");
            String parent = f.operation("FAILED", account, null, null, false, null, null, null);
            String child = f.operation("INITIATED", account, null, parent, false, null, null, null);
            f.alignRecovery(child, parent);
            assertBaselineHasNoCode(f, "OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH");
            f.updateBoolean("transaction_engine_operations", "operation_id", child, "requires_available_funds", true);
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "OPERATION-004", "OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH", child);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void detectsOperation005ReversalLinkMismatch() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String account = f.customerAccount("OPREV");
            String original = f.entry("REVERSED", "CUSTOMER_ACCOUNT", account, null);
            f.line(original, "DEBIT", "10.00", f.controlAccount);
            String reversal = f.entry("POSTED", "LEDGER_REVERSAL", original, original);
            String operation = f.operation("REVERSED", account, original, null, false, null, null, reversal);
            assertBaselineHasNoCode(f, "OPERATION_REVERSAL_LINK_MISMATCH");
            f.updateUuid("ledger_journal_entries", "entry_id", reversal, "reversal_of_entry_id", UUID.randomUUID().toString());
            ReconciliationReport report = reconcileWithoutWrites(f);
            assertFinding(report, "OPERATION-005", "OPERATION_REVERSAL_LINK_MISMATCH", operation);
        } finally {
            f.cleanup();
        }
    }

    @Test
    void runsAllFrozenRulesInsideRepeatableReadOnlySnapshot() {
        ReconciliationReport report = service.reconcile(Locale.ENGLISH);
        assertEquals("repeatable read", report.transactionIsolation());
        assertTrue(report.transactionReadOnly());
        assertEquals(16, report.enabledRuleCount());
        assertEquals(17, report.queryCount(), "SUBLEDGER-005 has two stable discrepancy codes");
        assertEquals(16, report.enabledRuleIds().stream().distinct().count());
        assertTrue(report.blockedRuleIds().contains("RESERVATION-004"));
    }

    @Test
    void resolvesFindingDescriptionsThroughArabicBundle() {
        ReconciliationReport report = service.reconcile(Locale.forLanguageTag("ar-EG"));
        assertEquals("repeatable read", report.transactionIsolation());
        assertTrue(report.transactionReadOnly());
        assertTrue(report.findings().stream().allMatch(f -> f.explanation() != null));
    }

    @Test
    void storesCompletedRunAndFindingsOnlyAfterReadOnlyScanCompletes() {
        Fixture f = new Fixture(jdbc);
        try {
            f.policy();
            String entry = f.entry("POSTED", "HISTORY_TEST", null, null);
            f.line(entry, "DEBIT", "10.00", f.account("HISTORY_A"));
            String credit = f.line(entry, "CREDIT", "10.00", f.account("HISTORY_B"));
            f.updateNumeric("ledger_journal_lines", "line_id", credit, "amount", "9.00");

            ReconciliationReport report = service.reconcile(Locale.ENGLISH);
            assertTrue(report.findings().stream()
                    .anyMatch(finding -> finding.discrepancyCode().equals("GL_UNBALANCED_POSTED_ENTRY")));

            history.store(report);

            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM reconciliation_runs WHERE run_id = ?
                    """, Integer.class, report.reconciliationRunId()));
            assertEquals(report.findings().size(), jdbc.queryForObject("""
                    SELECT COUNT(*) FROM reconciliation_findings WHERE run_id = ?
                    """, Integer.class, report.reconciliationRunId()));
            assertEquals(report.findings().size(), jdbc.queryForObject("""
                    SELECT finding_count FROM reconciliation_runs WHERE run_id = ?
                    """, Integer.class, report.reconciliationRunId()));
        } finally {
            f.cleanup();
        }
    }

    @Test
    void readOnlyRepeatableReadTransactionRejectsFinancialDml() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(Isolation.REPEATABLE_READ.value());
        template.setReadOnly(true);
        assertThrows(DataAccessException.class, () -> template.execute(status -> {
            jdbc.update("UPDATE ledger_currency_policies SET fraction_digits = fraction_digits WHERE FALSE");
            return null;
        }));

        try {
            Method method = FinancialReconciliationService.class.getMethod("reconcile", Locale.class);
            Transactional tx = method.getAnnotation(Transactional.class);
            assertNotNull(tx);
            assertEquals(Isolation.REPEATABLE_READ, tx.isolation());
            assertTrue(tx.readOnly());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void blockedInvariantCasesAreNotClaimedAsDetected() {
        ReconciliationReport report = service.reconcile(Locale.ENGLISH);
        Set<String> blocked = Set.of("GL-003", "GL-005", "SUBLEDGER-006", "RESERVATION-004",
                "RESERVATION-005", "OPERATION-006");
        assertEquals(blocked, Set.copyOf(report.blockedRuleIds()));
        assertTrue(blocked.stream().allMatch(id -> report.blockedRuleIds().contains(id)
                || !report.findings().stream().anyMatch(f -> f.ruleId().equals(id))));
        assertTrue(report.findings().stream().noneMatch(f -> blocked.contains(f.ruleId())));
    }

    private ReconciliationReport reconcileWithoutWrites(Fixture f) {
        Map<String, String> before = f.snapshot();
        ReconciliationReport report = service.reconcile(Locale.ENGLISH);
        Map<String, String> after = f.snapshot();
        assertEquals(before, after, "reconciliation changed financial fixture data");
        return report;
    }

    private void assertBaselineHasNoCode(Fixture fixture, String code) {
        ReconciliationReport baseline = service.reconcile(Locale.ENGLISH);
        assertFalse(baseline.findings().stream().anyMatch(f -> f.discrepancyCode().equals(code)
                && fixture.containsRecordId(f.recordId())),
                "valid baseline produced " + code);
    }

    private void assertFinding(ReconciliationReport report, String ruleId, String code, String recordId) {
        assertTrue(report.findings().stream().anyMatch(f -> f.ruleId().equals(ruleId)
                && f.discrepancyCode().equals(code) && f.recordId().equals(recordId)),
                () -> "missing finding " + ruleId + "/" + code + " for " + recordId + ": " + report.findings());
    }

    private static final class Fixture {
        private final JdbcTemplate jdbc;
        private final Map<String, List<String>> ids = new LinkedHashMap<>();
        private final Map<String, Integer> lineNumbers = new LinkedHashMap<>();
        private final String controlAccount = UUID.randomUUID().toString();
        private final String currency = "USD";

        Fixture(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
            track("ledger_accounts", "account_id", controlAccount);
        }

        void policy() {
            update("INSERT INTO ledger_currency_policies(currency_code,fraction_digits,rounding_mode,configured_by_user_id) VALUES('USD',2,'HALF_UP',?) ON CONFLICT DO NOTHING", UUID.randomUUID());
            update("INSERT INTO ledger_accounts(account_id,account_code,account_type,name_en,name_ar,created_by_user_id) VALUES(?,?,'ASSET','Fixture','اختبار',?) ON CONFLICT DO NOTHING", UUID.fromString(controlAccount), "RF" + suffix(), UUID.randomUUID());
        }

        String account(String code) {
            String id = UUID.randomUUID().toString();
            update("INSERT INTO ledger_accounts(account_id,account_code,account_type,name_en,name_ar,created_by_user_id) VALUES(?,?,'ASSET','Fixture','اختبار',?)", UUID.fromString(id), "R" + code + suffix(), UUID.randomUUID());
            track("ledger_accounts", "account_id", id);
            return id;
        }

        String customerAccount(String code) {
            String ledger = controlAccount;
            if (!ids.containsKey("ledger_accounts|account_id")) {
                account("CONTROL");
            }
            String id = UUID.randomUUID().toString();
            update("""
                    INSERT INTO customer_accounts(account_id,account_number,customer_profile_id,account_type,base_currency,
                        ledger_control_account_id,status,open_workflow_request_id,last_workflow_request_id,created_by_user_id)
                    VALUES(?,?,'00000000-0000-0000-0000-000000000001','INDIVIDUAL','USD',?,'ACTIVE',?,?,?)
                    """, UUID.fromString(id), "AC" + numeric12(), UUID.fromString(ledger), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            track("customer_accounts", "account_id", id);
            return id;
        }

        String entry(String status, String source, String sourceId, String reversalOf) {
            String id = UUID.randomUUID().toString();
            String ref = "LJ-" + numeric12();
            if ("DRAFT".equals(status)) {
                update("""
                        INSERT INTO ledger_journal_entries(entry_id,reference,status,currency_code,source_code,source_id,
                            correlation_id,reason_code,created_by_user_id,reversal_of_entry_id)
                        VALUES(?,?,'DRAFT','USD',?,?,?,'FIXTURE',?,?)
                        """, UUID.fromString(id), ref, source, nullableUuid(sourceId), "C" + suffix(), UUID.randomUUID(), nullableUuid(reversalOf));
            } else {
                update("""
                        INSERT INTO ledger_journal_entries(entry_id,reference,status,currency_code,source_code,source_id,
                            correlation_id,reason_code,created_by_user_id,posted_by_user_id,posted_at,reversal_of_entry_id)
                        VALUES(?,?,?,?,?,?,?,'FIXTURE',?, ?, CURRENT_TIMESTAMP, ?)
                        """, UUID.fromString(id), ref, status, currency, source, nullableUuid(sourceId), "C" + suffix(),
                        UUID.randomUUID(), UUID.randomUUID(), nullableUuid(reversalOf));
            }
            track("ledger_journal_entries", "entry_id", id);
            return id;
        }

        String line(String entry, String side, String amount, String account) {
            String id = UUID.randomUUID().toString();
            int number = lineNumbers.merge(entry, 1, Integer::sum);
            update("INSERT INTO ledger_journal_lines(line_id,entry_id,line_number,account_id,currency_code,side,amount) VALUES(?,?,?,?,?,?,?::numeric)",
                    UUID.fromString(id), UUID.fromString(entry), number, UUID.fromString(account), currency, side, amount);
            track("ledger_journal_lines", "line_id", id);
            return id;
        }

        String movement(String account, String entry, String currencyCode, String side, String amount) {
            String id = UUID.randomUUID().toString();
            update("INSERT INTO customer_account_ledger_movements(movement_id,account_id,ledger_entry_id,currency_code,side,amount) VALUES(?,?,?,?,?,?::numeric)",
                    UUID.fromString(id), nullableUuid(account), nullableUuid(entry), currencyCode, side, amount);
            track("customer_account_ledger_movements", "movement_id", id);
            return id;
        }

        String reservation(String account, String captureEntry, String status, String amount, String sourceType, String sourceId) {
            String id = UUID.randomUUID().toString();
            if ("CAPTURED".equals(status)) {
                update("""
                        INSERT INTO customer_account_balance_reservations(reservation_id,account_id,amount,currency_code,reason_code,
                            source_type,source_id,status,created_by_user_id,captured_at,capture_ledger_entry_id)
                        VALUES(?,?,?::numeric,'USD','FIXTURE',?,?, 'CAPTURED',?,CURRENT_TIMESTAMP,?)
                        """, UUID.fromString(id), nullableUuid(account), amount, sourceType, UUID.fromString(sourceId), UUID.randomUUID(), nullableUuid(captureEntry));
            } else {
                update("""
                        INSERT INTO customer_account_balance_reservations(reservation_id,account_id,amount,currency_code,reason_code,
                            source_type,source_id,status,created_by_user_id)
                        VALUES(?,?,?::numeric,'USD','FIXTURE',?,?,?,?)
                        """, UUID.fromString(id), nullableUuid(account), amount, sourceType, UUID.fromString(sourceId), status, UUID.randomUUID());
            }
            track("customer_account_balance_reservations", "reservation_id", id);
            return id;
        }

        String operation(String status, String account, String ledgerEntry, String recoveryOf, boolean funds,
                String referenceType, String referenceId, String reversalEntry) {
            String id = UUID.randomUUID().toString();
            String sourceId = UUID.randomUUID().toString();
            String hashA = hash(id, 'a');
            String hashB = hash(id, 'b');
            String hashC = hash(id, 'c');
            if ("FAILED".equals(status)) {
                update("""
                        INSERT INTO transaction_engine_operations(operation_id,operation_type,status,source_type,source_id,
                            customer_account_id,amount,currency_code,requires_available_funds,request_fingerprint,
                            idempotency_key_hash,request_hash,created_by_user_id,attempt_count,processing_started_at,failed_at,failure_code)
                        VALUES(?,'FIXTURE','FAILED','FIXTURE',?,?,10,'USD',?,?,?,?,?,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'FAILED')
                        """, UUID.fromString(id), UUID.fromString(sourceId), nullableUuid(account), funds, hashA, hashB, hashC, UUID.randomUUID());
            } else if ("INITIATED".equals(status)) {
                update("""
                        INSERT INTO transaction_engine_operations(operation_id,operation_type,status,source_type,source_id,
                            reference_type,reference_id,recovery_of_operation_id,customer_account_id,amount,currency_code,
                            requires_available_funds,request_fingerprint,idempotency_key_hash,request_hash,created_by_user_id)
                        VALUES(?,'FIXTURE','INITIATED','FIXTURE',?,?,?,?,?,10,'USD',?,?,?,?,?)
                        """, UUID.fromString(id), UUID.fromString(sourceId), referenceType, nullableUuid(referenceId), nullableUuid(recoveryOf), nullableUuid(account), funds, hashA, hashB, hashC, UUID.randomUUID());
            } else if ("COMPLETED".equals(status)) {
                update("""
                        INSERT INTO transaction_engine_operations(operation_id,operation_type,status,source_type,source_id,
                            customer_account_id,amount,currency_code,requires_available_funds,request_fingerprint,
                            idempotency_key_hash,request_hash,created_by_user_id,attempt_count,processing_started_at,
                            completed_at,ledger_entry_id,result_code)
                        VALUES(?,'FIXTURE','COMPLETED','FIXTURE',?,?,10,'USD',?,?,?,?,?,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,'OK')
                        """, UUID.fromString(id), UUID.fromString(sourceId), nullableUuid(account), funds, hashA, hashB, hashC, UUID.randomUUID(), nullableUuid(ledgerEntry));
            } else {
                update("""
                        INSERT INTO transaction_engine_operations(operation_id,operation_type,status,source_type,source_id,
                            customer_account_id,amount,currency_code,requires_available_funds,request_fingerprint,
                            idempotency_key_hash,request_hash,created_by_user_id,attempt_count,processing_started_at,
                            completed_at,reversed_at,ledger_entry_id,reversal_entry_id,result_code)
                        VALUES(?,'FIXTURE','REVERSED','FIXTURE',?,?,10,'USD',?,?,?,?,?,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?, 'OK')
                        """, UUID.fromString(id), UUID.fromString(sourceId), nullableUuid(account), funds, hashA, hashB, hashC, UUID.randomUUID(), nullableUuid(ledgerEntry), nullableUuid(reversalEntry));
            }
            track("transaction_engine_operations", "operation_id", id);
            return id;
        }

        int update(String sql, Object... args) {
            return jdbc.execute((Connection connection) -> {
                try (var setting = connection.createStatement()) {
                    setting.execute("SET session_replication_role = 'replica'");
                    try (var statement = connection.prepareStatement(sql)) {
                        for (int i = 0; i < args.length; i++) {
                            statement.setObject(i + 1, args[i]);
                        }
                        return statement.executeUpdate();
                    } finally {
                        setting.execute("SET session_replication_role = 'origin'");
                    }
                }
            });
        }

        void updateText(String table, String idColumn, String id, String column, String value) {
            update("UPDATE " + table + " SET " + column + " = ? WHERE " + idColumn + " = ?", value, UUID.fromString(id));
        }

        void updateUuid(String table, String idColumn, String id, String column, String value) {
            update("UPDATE " + table + " SET " + column + " = ? WHERE " + idColumn + " = ?",
                    nullableUuid(value), UUID.fromString(id));
        }

        void updateNumeric(String table, String idColumn, String id, String column, String value) {
            update("UPDATE " + table + " SET " + column + " = ?::numeric WHERE " + idColumn + " = ?",
                    value, UUID.fromString(id));
        }

        void updateBoolean(String table, String idColumn, String id, String column, boolean value) {
            update("UPDATE " + table + " SET " + column + " = ? WHERE " + idColumn + " = ?",
                    value, UUID.fromString(id));
        }

        void alignRecovery(String child, String parent) {
            update("""
                    UPDATE transaction_engine_operations child
                    SET source_id = parent.source_id,
                        request_fingerprint = parent.request_fingerprint
                    FROM transaction_engine_operations parent
                    WHERE child.operation_id = ? AND parent.operation_id = ?
                    """, UUID.fromString(child), UUID.fromString(parent));
        }

        void delete(String table, String idColumn, String id) {
            update("DELETE FROM " + table + " WHERE " + idColumn + " = ?", UUID.fromString(id));
        }

        Map<String, String> snapshot() {
            Map<String, String> result = new LinkedHashMap<>();
            ids.forEach((key, values) -> {
                String[] parts = key.split("\\|", 2);
                String in = values.stream().map(v -> "'" + v + "'").reduce((a, b) -> a + "," + b).orElse("''");
                String sql = "SELECT row_to_json(t)::text FROM (SELECT * FROM " + parts[0] + " WHERE " + parts[1]
                        + " IN (" + in + ") ORDER BY " + parts[1] + ") t";
                result.put(key, jdbc.queryForList(sql, String.class).toString());
            });
            return result;
        }

        boolean containsRecordId(String recordId) {
            return ids.values().stream().anyMatch(values -> values.contains(recordId));
        }

        void cleanup() {
            jdbc.execute((Connection connection) -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("SET session_replication_role = 'replica'");
                    for (String table : List.of("transaction_engine_operations", "customer_account_balance_reservations",
                            "customer_account_ledger_movements", "ledger_journal_lines", "ledger_journal_entries",
                            "customer_accounts", "ledger_accounts", "ledger_currency_policies")) {
                        ids.entrySet().stream().filter(e -> e.getKey().startsWith(table + "|"))
                                .flatMap(e -> e.getValue().stream())
                                .forEach(id -> {
                                    try {
                                        statement.executeUpdate("DELETE FROM " + table + " WHERE " + idColumn(table) + " = '" + id + "'");
                                    } catch (Exception ex) {
                                        throw new IllegalStateException(ex);
                                    }
                                });
                    }
                    statement.execute("SET session_replication_role = 'origin'");
                }
                return null;
            });
        }

        private void track(String table, String column, String id) {
            ids.computeIfAbsent(table + "|" + column, ignored -> new ArrayList<>()).add(id);
        }

        private String suffix() {
            return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        }

        private String suffix12() {
            return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        }

        private String numeric12() {
            String digits = UUID.randomUUID().toString().replaceAll("\\D", "");
            while (digits.length() < 12) {
                digits += "0";
            }
            return digits.substring(0, 12);
        }

        private String hash(String id, char suffix) {
            String value = id.replace("-", "") + suffix;
            return (value + "0".repeat(64)).substring(0, 64);
        }

        private static Object nullableUuid(String value) {
            return value == null ? null : UUID.fromString(value);
        }

        private static String idColumn(String table) {
            return switch (table) {
                case "ledger_currency_policies" -> "currency_code";
                case "ledger_accounts" -> "account_id";
                case "ledger_journal_entries" -> "entry_id";
                case "ledger_journal_lines" -> "line_id";
                case "customer_accounts" -> "account_id";
                case "customer_account_ledger_movements" -> "movement_id";
                case "customer_account_balance_reservations" -> "reservation_id";
                case "transaction_engine_operations" -> "operation_id";
                default -> throw new IllegalArgumentException(table);
            };
        }
    }
}
