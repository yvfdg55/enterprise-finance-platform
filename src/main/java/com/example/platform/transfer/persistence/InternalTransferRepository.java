package com.example.platform.transfer.persistence;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.transfer.domain.InternalTransferRecord;
import com.example.platform.transfer.domain.InternalTransferStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InternalTransferRepository {
    private final JdbcTemplate jdbc;
    public InternalTransferRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public int insert(InternalTransferRecord t, String keyHash, String requestHash) {
        return jdbc.update("""
                INSERT INTO internal_transfers(transfer_id, source_account_id, destination_account_id, amount,
                    currency_code, status, idempotency_key_hash, request_hash, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'INITIATED', ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, t.transferId(), t.sourceAccountId(), t.destinationAccountId(), t.amount(), t.currencyCode(),
                keyHash, requestHash, t.createdByUserId(), Timestamp.from(t.createdAt()), Timestamp.from(t.updatedAt()));
    }

    public Optional<InternalTransferRecord> findById(UUID id, boolean lock) {
        String sql = "SELECT * FROM internal_transfers WHERE transfer_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> map(rs.getObject("transfer_id", UUID.class),
                rs.getObject("source_account_id", UUID.class), rs.getObject("destination_account_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getString("currency_code"), rs.getString("status"),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(), instant(rs.getTimestamp("processing_started_at")),
                instant(rs.getTimestamp("completed_at")), instant(rs.getTimestamp("failed_at")),
                rs.getString("failure_code"), rs.getObject("source_reservation_id", UUID.class),
                rs.getObject("debit_ledger_entry_id", UUID.class), rs.getObject("credit_ledger_entry_id", UUID.class)), id)
                .stream().findFirst();
    }

    public Optional<InternalTransferRecord> findByKeyHash(String keyHash, boolean lock) {
        String sql = "SELECT transfer_id FROM internal_transfers WHERE idempotency_key_hash = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> rs.getObject("transfer_id", UUID.class), keyHash)
                .stream().findFirst().flatMap(id -> findById(id, lock));
    }

    public boolean requestHashEquals(UUID id, String hash) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM internal_transfers WHERE transfer_id = ? AND request_hash = ?",
                Integer.class, id, hash);
        return n != null && n == 1;
    }

    public int markProcessing(UUID id) {
        return jdbc.update("UPDATE internal_transfers SET status='PROCESSING', processing_started_at=CURRENT_TIMESTAMP WHERE transfer_id=? AND status='INITIATED'", id);
    }

    public int markCompleted(UUID id, UUID reservationId, UUID debitEntryId, UUID creditEntryId) {
        return jdbc.update("UPDATE internal_transfers SET status='COMPLETED', completed_at=CURRENT_TIMESTAMP, source_reservation_id=?, debit_ledger_entry_id=?, credit_ledger_entry_id=? WHERE transfer_id=? AND status='PROCESSING'",
                reservationId, debitEntryId, creditEntryId, id);
    }

    public int markFailed(UUID id, String code) {
        return jdbc.update("UPDATE internal_transfers SET status='FAILED', failed_at=CURRENT_TIMESTAMP, failure_code=? WHERE transfer_id=? AND status='PROCESSING'",
                code, id);
    }

    private InternalTransferRecord map(UUID id, UUID source, UUID destination, BigDecimal amount, String currency,
            String status, UUID actor, Instant created, Instant updated, Instant processing, Instant completed,
            Instant failed, String failure, UUID reservation, UUID debit, UUID credit) {
        return new InternalTransferRecord(id, source, destination, amount, currency,
                InternalTransferStatus.valueOf(status), actor, created, updated, processing, completed, failed,
                failure, reservation, debit, credit);
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
