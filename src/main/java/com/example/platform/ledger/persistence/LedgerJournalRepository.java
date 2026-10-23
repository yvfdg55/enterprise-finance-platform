package com.example.platform.ledger.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerEntryRecord;
import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerIdempotencyRecord;
import com.example.platform.ledger.domain.LedgerLineRecord;
import com.example.platform.ledger.domain.LedgerLineSide;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerJournalRepository {

    private final JdbcTemplate jdbc;

    public LedgerJournalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long nextReferenceNumber() {
        return jdbc.queryForObject("SELECT nextval('ledger_entry_reference_seq')", Long.class);
    }

    public void insertDraft(LedgerEntryRecord entry) {
        jdbc.update("""
                INSERT INTO ledger_journal_entries(entry_id, reference, status, currency_code, source_code,
                    source_id, correlation_id, reason_code, created_by_user_id, created_at,
                    posted_by_user_id, posted_at, reversal_of_entry_id)
                VALUES (?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?, NULL, NULL, ?)
                """, entry.entryId(), entry.reference(), entry.currencyCode(), entry.sourceCode(), entry.sourceId(),
                entry.correlationId(), entry.reasonCode(), entry.createdByUserId(), Timestamp.from(entry.createdAt()),
                entry.reversalOfEntryId());
    }

    public void insertLines(UUID entryId, String currencyCode, List<LedgerLineRecord> lines) {
        for (LedgerLineRecord line : lines) {
            jdbc.update("""
                    INSERT INTO ledger_journal_lines(line_id, entry_id, line_number, account_id,
                        currency_code, side, amount, reason_code)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, line.lineId(), entryId, line.lineNumber(), line.accountId(), currencyCode,
                    line.side().name(), line.amount(), line.reasonCode());
        }
    }

    public void deleteDraftLines(UUID entryId) {
        jdbc.update("DELETE FROM ledger_journal_lines WHERE entry_id = ?", entryId);
    }

    public Optional<LedgerEntryRecord> findEntry(UUID entryId, boolean lock) {
        String sql = "SELECT * FROM ledger_journal_entries WHERE entry_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, entryMapper(), entryId).stream().findFirst();
    }

    public List<LedgerLineRecord> findLines(UUID entryId) {
        return jdbc.query("SELECT * FROM ledger_journal_lines WHERE entry_id = ? ORDER BY line_number",
                lineMapper(), entryId);
    }

    public Optional<LedgerEntryRecord> findReversal(UUID originalEntryId) {
        return jdbc.query("SELECT * FROM ledger_journal_entries WHERE reversal_of_entry_id = ?",
                entryMapper(), originalEntryId).stream().findFirst();
    }

    public int post(UUID entryId, UUID actorId, Timestamp postedAt) {
        return jdbc.update("""
                UPDATE ledger_journal_entries SET status = 'POSTED', posted_by_user_id = ?, posted_at = ?
                WHERE entry_id = ? AND status = 'DRAFT'
                """, actorId, postedAt, entryId);
    }

    public int markReversed(UUID entryId) {
        return jdbc.update("UPDATE ledger_journal_entries SET status = 'REVERSED' WHERE entry_id = ? AND status = 'POSTED'",
                entryId);
    }

    public int claimIdempotency(String keyHash, String requestHash) {
        return jdbc.update("""
                INSERT INTO ledger_idempotency_requests(idempotency_key_hash, request_hash)
                VALUES (?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, keyHash, requestHash);
    }

    public Optional<LedgerIdempotencyRecord> findIdempotencyForUpdate(String keyHash) {
        return jdbc.query("""
                SELECT request_hash, entry_id FROM ledger_idempotency_requests
                WHERE idempotency_key_hash = ? FOR UPDATE
                """, (result, rowNumber) -> new LedgerIdempotencyRecord(result.getString("request_hash"),
                result.getObject("entry_id", UUID.class)), keyHash).stream().findFirst();
    }

    public int linkIdempotency(String keyHash, UUID entryId) {
        return jdbc.update("""
                UPDATE ledger_idempotency_requests SET entry_id = ?
                WHERE idempotency_key_hash = ? AND entry_id IS NULL
                """, entryId, keyHash);
    }

    public long countEntriesByStatus(String status) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE status = ?",
                Long.class, status);
    }

    private RowMapper<LedgerEntryRecord> entryMapper() {
        return this::mapEntry;
    }

    private LedgerEntryRecord mapEntry(ResultSet result, int rowNumber) throws SQLException {
        return new LedgerEntryRecord(result.getObject("entry_id", UUID.class), result.getString("reference"),
                LedgerEntryStatus.valueOf(result.getString("status")), result.getString("currency_code"),
                result.getString("source_code"), result.getObject("source_id", UUID.class),
                result.getString("correlation_id"), result.getString("reason_code"),
                result.getObject("created_by_user_id", UUID.class), result.getTimestamp("created_at").toInstant(),
                result.getObject("posted_by_user_id", UUID.class), instantOrNull(result.getTimestamp("posted_at")),
                result.getObject("reversal_of_entry_id", UUID.class), List.of());
    }

    private RowMapper<LedgerLineRecord> lineMapper() {
        return (result, rowNumber) -> new LedgerLineRecord(result.getObject("line_id", UUID.class),
                result.getInt("line_number"), result.getObject("account_id", UUID.class),
                result.getString("currency_code"), LedgerLineSide.valueOf(result.getString("side")),
                result.getBigDecimal("amount"), result.getString("reason_code"));
    }

    private java.time.Instant instantOrNull(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
