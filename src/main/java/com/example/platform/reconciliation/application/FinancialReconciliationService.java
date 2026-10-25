package com.example.platform.reconciliation.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.example.platform.reconciliation.domain.ReconciliationFinding;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import com.example.platform.reconciliation.persistence.ReconciliationReadRepository;
import com.example.platform.reconciliation.persistence.ReconciliationReadRepository.RawFinding;
import com.example.platform.reconciliation.persistence.ReconciliationReadRepository.TransactionState;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

@Service
public class FinancialReconciliationService {

    private static final String RULE_SET_VERSION = "v1";

    private final JdbcTemplate jdbc;
    private final ReconciliationReadRepository readRepository;
    private final MessageSource messages;

    public FinancialReconciliationService(JdbcTemplate jdbc, ReconciliationReadRepository readRepository,
            MessageSource messages) {
        this.jdbc = jdbc;
        this.readRepository = readRepository;
        this.messages = messages;
    }

    /**
     * Internal-only read operation. No audit writer is called because the existing audit service
     * persists in a separate transaction and would violate this method's strict source read-only contract.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public ReconciliationReport reconcile(Locale locale) {
        UUID runId = UUID.randomUUID();
        Instant startedAt = Instant.now();
        Locale requestedLocale = locale == null ? Locale.ENGLISH : locale;

        // SET LOCAL is transaction metadata, not a financial mutation. It is executed before rule queries.
        jdbc.execute("SET LOCAL statement_timeout = '30s'");
        jdbc.execute("SET LOCAL lock_timeout = '2s'");
        TransactionState state = readRepository.transactionState();
        if (!"repeatable read".equalsIgnoreCase(state.isolation()) || !state.readOnly()) {
            throw new IllegalStateException("Reconciliation requires PostgreSQL REPEATABLE READ and READ ONLY");
        }

        List<RuleQuery> rules = rules();
        List<ReconciliationFinding> findings = new ArrayList<>();
        int queryCount = 0;
        for (RuleQuery rule : rules) {
            queryCount++;
            for (RawFinding raw : readRepository.find(rule.ruleId(), rule.code(), rule.severity(), rule.classification(), rule.sql())) {
                String messageKey = "reconciliation." + raw.discrepancyCode().toLowerCase(Locale.ROOT);
                String explanation = messages.getMessage(messageKey, null, requestedLocale);
                findings.add(new ReconciliationFinding(
                        runId,
                        Instant.now(),
                        raw.ruleId(),
                        raw.discrepancyCode(),
                        raw.severity(),
                        raw.classification(),
                        raw.recordType(),
                        raw.recordId(),
                        raw.evidence(),
                        "MANUAL_REVIEW".equals(raw.classification()),
                        messageKey,
                        explanation));
            }
        }
        return new ReconciliationReport(runId, startedAt, Instant.now(), state.isolation(), state.readOnly(),
                state.snapshotAt(), 16, queryCount,
                rules.stream().map(RuleQuery::ruleId).distinct().toList(),
                List.of("GL-003", "GL-005", "SUBLEDGER-006", "RESERVATION-004", "RESERVATION-005", "OPERATION-006"),
                List.copyOf(findings));
    }

    private List<RuleQuery> rules() {
        return List.of(
                new RuleQuery("GL-001", "GL_UNBALANCED_POSTED_ENTRY", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.glUnbalanced()),
                new RuleQuery("GL-002", "GL_CURRENCY_OR_PRECISION_MISMATCH", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.glCurrencyPrecision()),
                new RuleQuery("GL-004", "GL_REVERSAL_LINK_OR_INVERSION_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.glReversal()),
                new RuleQuery("SUBLEDGER-001", "SUBLEDGER_ORPHAN_MOVEMENT", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerOrphan()),
                new RuleQuery("SUBLEDGER-002", "SUBLEDGER_ACCOUNT_MAPPING_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerMapping()),
                new RuleQuery("SUBLEDGER-003", "SUBLEDGER_LINE_VALUE_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerLineValue()),
                new RuleQuery("SUBLEDGER-004", "SUBLEDGER_REVERSAL_LINK_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerReversal()),
                new RuleQuery("SUBLEDGER-005", "SUBLEDGER_MISSING_MOVEMENT", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerMissingMovement()),
                new RuleQuery("SUBLEDGER-005", "SUBLEDGER_DUPLICATE_MOVEMENT", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.subledgerDuplicateMovement()),
                new RuleQuery("RESERVATION-001", "RESERVATION_ILLEGAL_STATE", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.reservationLifecycle()),
                new RuleQuery("RESERVATION-002", "RESERVATION_CAPTURE_POSTING_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.reservationCapture()),
                new RuleQuery("RESERVATION-003", "RESERVATION_DUPLICATE_CAPTURE_REFERENCE", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.reservationDuplicateCapture()),
                new RuleQuery("OPERATION-001", "OPERATION_STATE_FIELD_MISMATCH", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.operationState()),
                new RuleQuery("OPERATION-002", "OPERATION_FINANCIAL_EFFECT_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.operationEffects()),
                new RuleQuery("OPERATION-003", "OPERATION_FAILED_WITH_FINANCIAL_EFFECT", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.failedOperationEffects()),
                new RuleQuery("OPERATION-004", "OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH", "HIGH", "DEFINITIVE",
                        ReconciliationReadRepository.recoveryEquivalence()),
                new RuleQuery("OPERATION-005", "OPERATION_REVERSAL_LINK_MISMATCH", "CRITICAL", "DEFINITIVE",
                        ReconciliationReadRepository.operationReversal()));
    }

    private record RuleQuery(String ruleId, String code, String severity, String classification, String sql) {
    }
}
