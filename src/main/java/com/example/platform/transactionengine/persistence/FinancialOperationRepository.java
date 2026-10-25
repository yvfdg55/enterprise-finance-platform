package com.example.platform.transactionengine.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.transactionengine.domain.FinancialOperationRecord;
import com.example.platform.transactionengine.domain.FinancialOperationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FinancialOperationRepository {

    private final JdbcTemplate jdbc;

    public FinancialOperationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int insert(FinancialOperationRecord operation, String idempotencyKeyHash, String requestHash) {
        return jdbc.update("""
                INSERT INTO transaction_engine_operations(
                    operation_id, operation_type, status, source_type, source_id, reference_type, reference_id,
                    recovery_of_operation_id, customer_account_id, amount, currency_code, requires_available_funds,
                    request_fingerprint, channel_code, idempotency_key_hash, request_hash, created_by_user_id, attempt_count,
                    created_at, updated_at)
                VALUES (?, ?, 'INITIATED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, operation.operationId(), operation.operationType(), operation.sourceType(), operation.sourceId(),
                operation.referenceType(), operation.referenceId(), operation.recoveryOfOperationId(),
                operation.customerAccountId(), operation.amount(), operation.currencyCode(),
                operation.requiresAvailableFunds(), operation.requestFingerprint(), operation.channelCode(), idempotencyKeyHash,
                requestHash, operation.createdByUserId());
    }

    public Optional<FinancialOperationRecord> findById(UUID operationId, boolean lock) {
        String sql = "SELECT * FROM transaction_engine_operations WHERE operation_id = ?"
                + (lock ? " FOR UPDATE" : "");
        return queryOne(sql, operationId);
    }

    public Optional<FinancialOperationRecord> findByIdempotencyHash(String keyHash, boolean lock) {
        String sql = "SELECT * FROM transaction_engine_operations WHERE idempotency_key_hash = ?"
                + (lock ? " FOR UPDATE" : "");
        return queryOne(sql, keyHash);
    }

    public Optional<FinancialOperationRecord> findByLedgerEntryForUpdate(UUID ledgerEntryId) {
        return queryOne("""
                SELECT * FROM transaction_engine_operations
                WHERE ledger_entry_id = ? AND status = 'COMPLETED'
                FOR UPDATE
                """, ledgerEntryId);
    }

    public int markProcessing(UUID operationId) {
        return jdbc.update("""
                UPDATE transaction_engine_operations
                SET status = 'PROCESSING', attempt_count = attempt_count + 1,
                    processing_started_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE operation_id = ? AND status = 'INITIATED'
                """, operationId);
    }

    public int markCompleted(UUID operationId, UUID ledgerEntryId, UUID reservationId, String resultCode) {
        return jdbc.update("""
                UPDATE transaction_engine_operations
                SET status = 'COMPLETED', ledger_entry_id = ?, reservation_id = ?,
                    completed_at = CURRENT_TIMESTAMP, result_code = ?, updated_at = CURRENT_TIMESTAMP
                WHERE operation_id = ? AND status = 'PROCESSING'
                """, ledgerEntryId, reservationId, resultCode, operationId);
    }

    public int markFailed(UUID operationId, String failureCode) {
        return jdbc.update("""
                UPDATE transaction_engine_operations
                SET status = 'FAILED', failed_at = CURRENT_TIMESTAMP,
                    failure_code = ?, updated_at = CURRENT_TIMESTAMP
                WHERE operation_id = ? AND status = 'PROCESSING'
                """, failureCode, operationId);
    }

    public int markReversed(UUID operationId, UUID reversalEntryId) {
        return jdbc.update("""
                UPDATE transaction_engine_operations
                SET status = 'REVERSED', reversal_entry_id = ?, reversed_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE operation_id = ? AND status = 'COMPLETED'
                """, reversalEntryId, operationId);
    }

    public boolean isMatchingPostedAccountEntry(UUID entryId, UUID customerAccountId,
            BigDecimal amount, String currencyCode) {
        Integer matches = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM ledger_journal_entries e
                JOIN customer_accounts a ON a.account_id = ?
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                    AND l.account_id = a.ledger_control_account_id
                WHERE e.entry_id = ? AND e.status = 'POSTED' AND e.source_code = 'CUSTOMER_ACCOUNT'
                  AND e.source_id = a.account_id AND e.currency_code = ?
                  AND e.reversal_of_entry_id IS NULL AND l.currency_code = ? AND l.amount = ?
                  AND (SELECT COUNT(*) FROM ledger_journal_lines matched
                       WHERE matched.entry_id = e.entry_id
                         AND matched.account_id = a.ledger_control_account_id) = 1
                """, Integer.class, customerAccountId, entryId, currencyCode, currencyCode, amount);
        return matches != null && matches == 1;
    }

    public boolean isMatchingReservation(UUID reservationId, UUID customerAccountId, UUID operationId,
            BigDecimal amount, String currencyCode, UUID ledgerEntryId, boolean requiresAvailableFunds) {
        Integer matches = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM customer_account_balance_reservations r
                WHERE r.reservation_id = ? AND r.account_id = ? AND r.source_type = 'TRANSACTION_ENGINE'
                  AND r.source_id = ? AND r.amount = ? AND r.currency_code = ? AND r.status = 'CAPTURED'
                  AND r.capture_ledger_entry_id = ?
                """, Integer.class, reservationId, customerAccountId, operationId, amount,
                currencyCode, ledgerEntryId);
        return matches != null && matches == 1 && requiresAvailableFunds;
    }

    public boolean requestHashEquals(UUID operationId, String expectedHash) {
        Integer matches = jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations
                WHERE operation_id = ? AND request_hash = ?
                """, Integer.class, operationId, expectedHash);
        return matches != null && matches == 1;
    }

    public boolean isFailedOperation(UUID operationId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM transaction_engine_operations
                WHERE operation_id = ? AND status = 'FAILED'
                """, Integer.class, operationId);
        return count != null && count == 1;
    }

    private Optional<FinancialOperationRecord> queryOne(String sql, Object... parameters) {
        List<FinancialOperationRecord> records = jdbc.query(sql, this::map, parameters);
        return records.stream().findFirst();
    }

    private FinancialOperationRecord map(ResultSet rs, int row) throws SQLException {
        return new FinancialOperationRecord(
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_type"),
                FinancialOperationStatus.valueOf(rs.getString("status")),
                rs.getString("source_type"),
                rs.getObject("source_id", UUID.class),
                rs.getString("reference_type"),
                rs.getObject("reference_id", UUID.class),
                rs.getObject("recovery_of_operation_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class),
                rs.getBigDecimal("amount"),
                rs.getString("currency_code"),
                rs.getBoolean("requires_available_funds"),
                rs.getString("request_fingerprint"),
                rs.getObject("created_by_user_id", UUID.class),
                rs.getInt("attempt_count"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getTimestamp("processing_started_at") == null ? null : rs.getTimestamp("processing_started_at").toInstant(),
                rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
                rs.getTimestamp("failed_at") == null ? null : rs.getTimestamp("failed_at").toInstant(),
                rs.getTimestamp("reversed_at") == null ? null : rs.getTimestamp("reversed_at").toInstant(),
                rs.getObject("ledger_entry_id", UUID.class),
                rs.getObject("reservation_id", UUID.class),
                rs.getObject("reversal_entry_id", UUID.class),
                rs.getString("result_code"),
                rs.getString("failure_code"),
                rs.getString("channel_code"));
    }
}
