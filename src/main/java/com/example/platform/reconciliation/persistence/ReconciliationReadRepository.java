package com.example.platform.reconciliation.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReconciliationReadRepository {

    private final JdbcTemplate jdbc;

    public ReconciliationReadRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public TransactionState transactionState() {
        return jdbc.queryForObject("""
                SELECT current_setting('transaction_isolation') AS isolation,
                       current_setting('transaction_read_only') AS read_only,
                       CURRENT_TIMESTAMP AS snapshot_at
                """, (rs, row) -> new TransactionState(
                rs.getString("isolation"),
                "on".equalsIgnoreCase(rs.getString("read_only")),
                rs.getTimestamp("snapshot_at").toInstant()));
    }

    public List<RawFinding> find(String ruleId, String discrepancyCode, String severity, String classification,
            String sql) {
        return jdbc.query(sql, (rs, row) -> new RawFinding(
                ruleId,
                discrepancyCode,
                severity,
                classification,
                rs.getString("record_type"),
                rs.getString("record_id"),
                rs.getString("evidence")));
    }

    public record TransactionState(String isolation, boolean readOnly, java.time.Instant snapshotAt) {
    }

    public record RawFinding(String ruleId, String discrepancyCode, String severity, String classification,
            String recordType, String recordId, String evidence) {
    }

    public static String glUnbalanced() {
        return """
                SELECT 'ledger_journal_entry' AS record_type, e.entry_id::text AS record_id,
                       concat_ws('|', 'status=' || e.status, 'currency=' || e.currency_code,
                           'debit=' || COALESCE(SUM(l.amount) FILTER (WHERE l.side = 'DEBIT'), 0),
                           'credit=' || COALESCE(SUM(l.amount) FILTER (WHERE l.side = 'CREDIT'), 0),
                           'line_count=' || COUNT(l.line_id)) AS evidence
                FROM ledger_journal_entries e
                LEFT JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                WHERE e.status IN ('POSTED', 'REVERSED')
                GROUP BY e.entry_id, e.status, e.currency_code
                HAVING COUNT(l.line_id) < 2
                    OR COALESCE(SUM(l.amount) FILTER (WHERE l.side = 'DEBIT'), 0)
                       <> COALESCE(SUM(l.amount) FILTER (WHERE l.side = 'CREDIT'), 0)
                    OR COALESCE(SUM(l.amount) FILTER (WHERE l.side = 'DEBIT'), 0) <= 0
                ORDER BY e.entry_id
                """;
    }

    public static String glCurrencyPrecision() {
        return """
                SELECT 'ledger_journal_line' AS record_type, l.line_id::text AS record_id,
                       concat_ws('|', 'entry_id=' || l.entry_id, 'entry_currency=' || e.currency_code,
                           'line_currency=' || l.currency_code, 'amount=' || l.amount,
                           'fraction_digits=' || p.fraction_digits) AS evidence
                FROM ledger_journal_lines l
                JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
                JOIN ledger_currency_policies p ON p.currency_code = e.currency_code
                WHERE e.status IN ('POSTED', 'REVERSED')
                  AND (l.currency_code <> e.currency_code
                       OR l.amount <> round(l.amount, p.fraction_digits::integer))
                ORDER BY l.line_id
                """;
    }

    public static String glReversal() {
        return """
                SELECT 'ledger_journal_entry' AS record_type, r.entry_id::text AS record_id,
                       concat_ws('|', 'original=' || r.reversal_of_entry_id,
                           'reversal_status=' || r.status, 'original_status=' || COALESCE(o.status, 'MISSING'),
                           'reversal_currency=' || r.currency_code,
                           'original_currency=' || COALESCE(o.currency_code, 'MISSING')) AS evidence
                FROM ledger_journal_entries r
                LEFT JOIN ledger_journal_entries o ON o.entry_id = r.reversal_of_entry_id
                WHERE r.reversal_of_entry_id IS NOT NULL
                  AND (o.entry_id IS NULL OR o.status NOT IN ('POSTED', 'REVERSED')
                       OR o.currency_code <> r.currency_code
                       OR (SELECT COUNT(*) FROM ledger_journal_lines x WHERE x.entry_id = r.entry_id)
                          < 2
                       OR (SELECT COUNT(*) FROM ledger_journal_lines x WHERE x.entry_id = r.entry_id)
                          <> (SELECT COUNT(*) FROM ledger_journal_lines x WHERE x.entry_id = o.entry_id)
                       OR EXISTS (
                           SELECT 1
                           FROM ledger_journal_lines rl
                           LEFT JOIN ledger_journal_lines ol
                             ON ol.entry_id = o.entry_id
                            AND ol.line_number = rl.line_number
                            AND ol.account_id = rl.account_id
                            AND ol.currency_code = rl.currency_code
                            AND ol.amount = rl.amount
                            AND ol.side <> rl.side
                           WHERE rl.entry_id = r.entry_id AND ol.line_id IS NULL))
                ORDER BY r.entry_id
                """;
    }

    public static String subledgerOrphan() {
        return """
                SELECT 'customer_account_ledger_movement' AS record_type, m.movement_id::text AS record_id,
                       concat_ws('|', 'ledger_entry_id=' || m.ledger_entry_id,
                           'entry_status=' || COALESCE(e.status, 'MISSING')) AS evidence
                FROM customer_account_ledger_movements m
                LEFT JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE e.entry_id IS NULL OR e.status NOT IN ('POSTED', 'REVERSED')
                ORDER BY m.movement_id
                """;
    }

    public static String subledgerMapping() {
        return """
                SELECT 'customer_account_ledger_movement' AS record_type, m.movement_id::text AS record_id,
                       concat_ws('|', 'account_id=' || m.account_id, 'movement_currency=' || m.currency_code,
                           'base_currency=' || a.base_currency, 'entry_source=' || e.source_code,
                           'entry_source_id=' || COALESCE(e.source_id::text, 'NULL'),
                           'control_account=' || a.ledger_control_account_id) AS evidence
                FROM customer_account_ledger_movements m
                JOIN customer_accounts a ON a.account_id = m.account_id
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.currency_code <> a.base_currency
                   OR e.currency_code <> a.base_currency
                   OR (m.reversal_of_movement_id IS NULL AND
                       (e.source_code <> 'CUSTOMER_ACCOUNT' OR e.source_id <> a.account_id
                        OR e.reversal_of_entry_id IS NOT NULL))
                   OR (m.reversal_of_movement_id IS NOT NULL AND
                       (e.source_code <> 'LEDGER_REVERSAL' OR e.reversal_of_entry_id IS NULL))
                ORDER BY m.movement_id
                """;
    }

    public static String subledgerLineValue() {
        return """
                SELECT 'customer_account_ledger_movement' AS record_type, m.movement_id::text AS record_id,
                       concat_ws('|', 'entry_id=' || m.ledger_entry_id, 'movement_side=' || m.side,
                           'movement_amount=' || m.amount, 'movement_currency=' || m.currency_code,
                           'control_line_count=' || COUNT(l.line_id),
                           'control_side=' || COALESCE(MIN(l.side), 'MISSING'),
                           'control_amount=' || COALESCE(MIN(l.amount)::text, 'MISSING')) AS evidence
                FROM customer_account_ledger_movements m
                JOIN customer_accounts a ON a.account_id = m.account_id
                LEFT JOIN ledger_journal_lines l
                  ON l.entry_id = m.ledger_entry_id AND l.account_id = a.ledger_control_account_id
                GROUP BY m.movement_id, m.ledger_entry_id, m.side, m.amount, m.currency_code,
                         a.ledger_control_account_id
                HAVING COUNT(l.line_id) <> 1
                    OR MIN(l.side) <> MIN(m.side)
                    OR MIN(l.amount) <> MIN(m.amount)
                    OR EXISTS (SELECT 1 FROM ledger_journal_lines x
                               WHERE x.entry_id = m.ledger_entry_id
                                 AND x.account_id = a.ledger_control_account_id
                                 AND x.currency_code <> m.currency_code)
                ORDER BY m.movement_id
                """;
    }

    public static String subledgerReversal() {
        return """
                SELECT 'customer_account_ledger_movement' AS record_type, m.movement_id::text AS record_id,
                       concat_ws('|', 'original_movement=' || m.reversal_of_movement_id,
                           'entry_id=' || m.ledger_entry_id,
                           'entry_reversal_of=' || COALESCE(e.reversal_of_entry_id::text, 'NULL')) AS evidence
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                LEFT JOIN customer_account_ledger_movements o ON o.movement_id = m.reversal_of_movement_id
                WHERE m.reversal_of_movement_id IS NOT NULL
                  AND (o.movement_id IS NULL OR o.account_id <> m.account_id
                       OR o.currency_code <> m.currency_code OR o.amount <> m.amount
                       OR o.side = m.side OR e.source_code <> 'LEDGER_REVERSAL'
                       OR e.source_id <> o.ledger_entry_id OR e.reversal_of_entry_id <> o.ledger_entry_id)
                ORDER BY m.movement_id
                """;
    }

    public static String subledgerMissingMovement() {
        return """
                SELECT 'ledger_journal_entry' AS record_type, e.entry_id::text AS record_id,
                       'movement_count=' || COUNT(m.movement_id) AS evidence
                FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                JOIN customer_accounts a ON a.ledger_control_account_id = l.account_id
                    AND a.base_currency = e.currency_code
                LEFT JOIN customer_account_ledger_movements m ON m.ledger_entry_id = e.entry_id
                WHERE e.status IN ('POSTED', 'REVERSED')
                  AND e.source_code = 'CUSTOMER_ACCOUNT'
                  AND e.reversal_of_entry_id IS NULL
                GROUP BY e.entry_id
                HAVING COUNT(m.movement_id) = 0
                ORDER BY e.entry_id
                """;
    }

    public static String subledgerDuplicateMovement() {
        return """
                SELECT 'ledger_journal_entry' AS record_type, e.entry_id::text AS record_id,
                       'movement_count=' || COUNT(m.movement_id) AS evidence
                FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                JOIN customer_accounts a ON a.ledger_control_account_id = l.account_id
                    AND a.base_currency = e.currency_code
                JOIN customer_account_ledger_movements m ON m.ledger_entry_id = e.entry_id
                WHERE e.status IN ('POSTED', 'REVERSED')
                  AND e.source_code = 'CUSTOMER_ACCOUNT'
                  AND e.reversal_of_entry_id IS NULL
                GROUP BY e.entry_id
                HAVING COUNT(m.movement_id) > 1
                ORDER BY e.entry_id
                """;
    }

    public static String reservationLifecycle() {
        return """
                SELECT 'customer_account_balance_reservation' AS record_type, r.reservation_id::text AS record_id,
                       concat_ws('|', 'status=' || r.status, 'created_at=' || r.created_at,
                           'released_at=' || COALESCE(r.released_at::text, 'NULL'),
                           'captured_at=' || COALESCE(r.captured_at::text, 'NULL'),
                           'expired_at=' || COALESCE(r.expired_at::text, 'NULL')) AS evidence
                FROM customer_account_balance_reservations r
                WHERE r.status NOT IN ('ACTIVE', 'RELEASED', 'CAPTURED', 'EXPIRED')
                   OR (r.status = 'ACTIVE' AND (r.released_at IS NOT NULL OR r.captured_at IS NOT NULL
                                                OR r.expired_at IS NOT NULL OR r.capture_ledger_entry_id IS NOT NULL))
                   OR (r.status = 'RELEASED' AND (r.released_at IS NULL OR r.captured_at IS NOT NULL
                                                  OR r.expired_at IS NOT NULL OR r.capture_ledger_entry_id IS NOT NULL))
                   OR (r.status = 'CAPTURED' AND (r.captured_at IS NULL OR r.released_at IS NOT NULL
                                                  OR r.expired_at IS NOT NULL OR r.capture_ledger_entry_id IS NULL))
                   OR (r.status = 'EXPIRED' AND (r.expired_at IS NULL OR r.released_at IS NOT NULL
                                                 OR r.captured_at IS NOT NULL OR r.capture_ledger_entry_id IS NOT NULL))
                ORDER BY r.reservation_id
                """;
    }

    public static String reservationCapture() {
        return """
                SELECT 'customer_account_balance_reservation' AS record_type, r.reservation_id::text AS record_id,
                       concat_ws('|', 'capture_entry=' || COALESCE(r.capture_ledger_entry_id::text, 'NULL'),
                           'reservation_account=' || r.account_id, 'reservation_amount=' || r.amount,
                           'reservation_currency=' || r.currency_code,
                           'entry_status=' || COALESCE(e.status, 'MISSING'),
                           'movement_count=' || (SELECT COUNT(*) FROM customer_account_ledger_movements m
                                                  WHERE m.ledger_entry_id = r.capture_ledger_entry_id)) AS evidence
                FROM customer_account_balance_reservations r
                LEFT JOIN ledger_journal_entries e ON e.entry_id = r.capture_ledger_entry_id
                LEFT JOIN customer_accounts a ON a.account_id = r.account_id
                WHERE r.status = 'CAPTURED'
                  AND (e.entry_id IS NULL OR e.status <> 'POSTED' OR e.source_code <> 'CUSTOMER_ACCOUNT'
                       OR e.source_id <> r.account_id OR e.reversal_of_entry_id IS NOT NULL
                       OR e.currency_code <> r.currency_code
                       OR (SELECT COUNT(*) FROM ledger_journal_lines l
                           WHERE l.entry_id = e.entry_id AND l.account_id = a.ledger_control_account_id) <> 1
                       OR (SELECT MIN(l.side) FROM ledger_journal_lines l
                           WHERE l.entry_id = e.entry_id AND l.account_id = a.ledger_control_account_id) <> 'DEBIT'
                       OR (SELECT MIN(l.amount) FROM ledger_journal_lines l
                           WHERE l.entry_id = e.entry_id AND l.account_id = a.ledger_control_account_id) <> r.amount
                       OR (SELECT COUNT(*) FROM customer_account_ledger_movements m
                           WHERE m.ledger_entry_id = r.capture_ledger_entry_id) <> 1)
                ORDER BY r.reservation_id
                """;
    }

    public static String reservationDuplicateCapture() {
        return """
                SELECT 'ledger_journal_entry' AS record_type, r.capture_ledger_entry_id::text AS record_id,
                       'capture_reference_count=' || COUNT(*) AS evidence
                FROM customer_account_balance_reservations r
                WHERE r.capture_ledger_entry_id IS NOT NULL
                GROUP BY r.capture_ledger_entry_id
                HAVING COUNT(*) > 1
                ORDER BY r.capture_ledger_entry_id
                """;
    }

    public static String operationState() {
        return """
                SELECT 'transaction_engine_operation' AS record_type, o.operation_id::text AS record_id,
                       concat_ws('|', 'status=' || o.status, 'attempt_count=' || o.attempt_count,
                           'ledger_entry=' || COALESCE(o.ledger_entry_id::text, 'NULL'),
                           'reservation=' || COALESCE(o.reservation_id::text, 'NULL')) AS evidence
                FROM transaction_engine_operations o
                WHERE (o.status IN ('COMPLETED', 'REVERSED') AND (o.completed_at IS NULL OR o.result_code IS NULL))
                   OR (o.status NOT IN ('COMPLETED', 'REVERSED') AND (o.completed_at IS NOT NULL OR o.result_code IS NOT NULL))
                   OR (o.status = 'FAILED' AND (o.failed_at IS NULL OR o.failure_code IS NULL))
                   OR (o.status <> 'FAILED' AND (o.failed_at IS NOT NULL OR o.failure_code IS NOT NULL))
                   OR (o.status = 'REVERSED' AND (o.reversed_at IS NULL OR o.reversal_entry_id IS NULL))
                   OR (o.status <> 'REVERSED' AND (o.reversed_at IS NOT NULL OR o.reversal_entry_id IS NOT NULL))
                   OR (o.status = 'INITIATED' AND (o.attempt_count <> 0 OR o.processing_started_at IS NOT NULL))
                   OR (o.status <> 'INITIATED' AND (o.attempt_count <= 0 OR o.processing_started_at IS NULL))
                   OR (o.status IN ('INITIATED', 'PROCESSING', 'FAILED')
                       AND (o.ledger_entry_id IS NOT NULL OR o.reservation_id IS NOT NULL))
                   OR (o.status IN ('COMPLETED', 'REVERSED') AND o.ledger_entry_id IS NULL)
                   OR (o.requires_available_funds AND o.status IN ('COMPLETED', 'REVERSED') AND o.reservation_id IS NULL)
                ORDER BY o.operation_id
                """;
    }

    public static String operationEffects() {
        return """
                SELECT 'transaction_engine_operation' AS record_type, o.operation_id::text AS record_id,
                       concat_ws('|', 'status=' || o.status, 'ledger_entry=' || COALESCE(o.ledger_entry_id::text, 'NULL'),
                           'reservation=' || COALESCE(o.reservation_id::text, 'NULL'), 'amount=' || o.amount,
                           'currency=' || o.currency_code) AS evidence
                FROM transaction_engine_operations o
                LEFT JOIN ledger_journal_entries e ON e.entry_id = o.ledger_entry_id
                LEFT JOIN customer_accounts a ON a.account_id = o.customer_account_id
                WHERE o.status IN ('COMPLETED', 'REVERSED')
                  AND (e.entry_id IS NULL OR e.status <> 'POSTED' OR e.source_code <> 'CUSTOMER_ACCOUNT'
                       OR e.source_id <> o.customer_account_id OR e.currency_code <> o.currency_code
                       OR e.reversal_of_entry_id IS NOT NULL
                       OR (SELECT COUNT(*) FROM ledger_journal_lines l
                           WHERE l.entry_id = e.entry_id AND l.account_id = a.ledger_control_account_id
                             AND l.currency_code = o.currency_code) <> 1
                       OR (SELECT MIN(l.amount) FROM ledger_journal_lines l
                           WHERE l.entry_id = e.entry_id AND l.account_id = a.ledger_control_account_id
                             AND l.currency_code = o.currency_code) <> o.amount
                       OR (SELECT COUNT(*) FROM customer_account_ledger_movements m
                           WHERE m.ledger_entry_id = o.ledger_entry_id) <> 1
                       OR (o.requires_available_funds AND NOT EXISTS (
                           SELECT 1 FROM customer_account_balance_reservations r
                           WHERE r.reservation_id = o.reservation_id AND r.status = 'CAPTURED'
                             AND r.account_id = o.customer_account_id AND r.amount = o.amount
                             AND r.currency_code = o.currency_code AND r.source_type = 'TRANSACTION_ENGINE'
                             AND r.source_id = o.operation_id AND r.capture_ledger_entry_id = o.ledger_entry_id)))
                ORDER BY o.operation_id
                """;
    }

    public static String failedOperationEffects() {
        return """
                SELECT 'transaction_engine_operation' AS record_type, o.operation_id::text AS record_id,
                       concat_ws('|', 'status=' || o.status,
                           'ledger_entry=' || COALESCE(o.ledger_entry_id::text, 'NULL'),
                           'reservation=' || COALESCE(o.reservation_id::text, 'NULL'),
                           'source_reservation_count=' || (SELECT COUNT(*)
                               FROM customer_account_balance_reservations r
                               WHERE r.source_type = 'TRANSACTION_ENGINE' AND r.source_id = o.operation_id)) AS evidence
                FROM transaction_engine_operations o
                WHERE o.status = 'FAILED'
                  AND (o.ledger_entry_id IS NOT NULL OR o.reservation_id IS NOT NULL
                       OR EXISTS (SELECT 1 FROM customer_account_balance_reservations r
                                  WHERE r.source_type = 'TRANSACTION_ENGINE' AND r.source_id = o.operation_id))
                ORDER BY o.operation_id
                """;
    }

    public static String recoveryEquivalence() {
        return """
                SELECT 'transaction_engine_operation' AS record_type, child.operation_id::text AS record_id,
                       concat_ws('|', 'parent=' || child.recovery_of_operation_id,
                           'child_requires_available_funds=' || child.requires_available_funds,
                           'parent_requires_available_funds=' || COALESCE(parent.requires_available_funds::text, 'MISSING')) AS evidence
                FROM transaction_engine_operations child
                LEFT JOIN transaction_engine_operations parent
                  ON parent.operation_id = child.recovery_of_operation_id
                WHERE child.recovery_of_operation_id IS NOT NULL
                  AND (parent.operation_id IS NULL OR parent.status <> 'FAILED'
                       OR parent.operation_type <> child.operation_type
                       OR parent.source_type <> child.source_type OR parent.source_id <> child.source_id
                       OR parent.reference_type IS DISTINCT FROM child.reference_type
                       OR parent.reference_id IS DISTINCT FROM child.reference_id
                       OR parent.customer_account_id <> child.customer_account_id
                       OR parent.amount <> child.amount OR parent.currency_code <> child.currency_code
                       OR parent.requires_available_funds <> child.requires_available_funds
                       OR parent.request_fingerprint <> child.request_fingerprint)
                UNION ALL
                SELECT 'transaction_engine_operation' AS record_type, child.recovery_of_operation_id::text AS record_id,
                       'recovery_count=' || COUNT(*) AS evidence
                FROM transaction_engine_operations child
                WHERE child.recovery_of_operation_id IS NOT NULL
                GROUP BY child.recovery_of_operation_id
                HAVING COUNT(*) > 1
                ORDER BY record_id
                """;
    }

    public static String operationReversal() {
        return """
                SELECT 'transaction_engine_operation' AS record_type, o.operation_id::text AS record_id,
                       concat_ws('|', 'original_entry=' || COALESCE(o.ledger_entry_id::text, 'NULL'),
                           'reversal_entry=' || COALESCE(o.reversal_entry_id::text, 'NULL'),
                           'original_status=' || COALESCE(original.status, 'MISSING'),
                           'reversal_status=' || COALESCE(reversal.status, 'MISSING'),
                           'reversal_of=' || COALESCE(reversal.reversal_of_entry_id::text, 'NULL')) AS evidence
                FROM transaction_engine_operations o
                LEFT JOIN ledger_journal_entries original ON original.entry_id = o.ledger_entry_id
                LEFT JOIN ledger_journal_entries reversal ON reversal.entry_id = o.reversal_entry_id
                WHERE o.status = 'REVERSED'
                  AND (o.ledger_entry_id IS NULL OR o.reversal_entry_id IS NULL
                       OR original.status <> 'REVERSED' OR reversal.status <> 'POSTED'
                       OR reversal.reversal_of_entry_id <> o.ledger_entry_id)
                ORDER BY o.operation_id
                """;
    }
}
