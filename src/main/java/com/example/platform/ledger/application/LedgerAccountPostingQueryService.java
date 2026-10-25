package com.example.platform.ledger.application;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerLineSide;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal read port used by the customer-account subledger bridge; no REST endpoint is exposed. */
@Service
public class LedgerAccountPostingQueryService {

    private final JdbcTemplate jdbc;

    public LedgerAccountPostingQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Optional<LedgerAccountPostingSnapshot> findAccountLine(UUID entryId, UUID ledgerAccountId) {
        List<LedgerAccountPostingSnapshot> rows = jdbc.query("""
                SELECT e.entry_id, e.status, e.currency_code, e.source_code, e.source_id,
                       e.reversal_of_entry_id, e.posted_by_user_id, e.posted_at,
                       l.account_id, l.side, l.amount,
                       (SELECT COUNT(*) FROM ledger_journal_lines all_lines
                        WHERE all_lines.entry_id = e.entry_id AND all_lines.account_id = ?) AS matching_line_count
                FROM ledger_journal_entries e
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id AND l.account_id = ?
                WHERE e.entry_id = ?
                """, this::mapSnapshot, ledgerAccountId, ledgerAccountId, entryId);
        return rows.stream().findFirst();
    }

    @Transactional(readOnly = true)
    public BigDecimal generalLedgerBalance(UUID ledgerAccountId, String currencyCode) {
        BigDecimal balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE -l.amount END), 0)
                FROM ledger_journal_lines l
                JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
                WHERE l.account_id = ? AND l.currency_code = ?
                  AND e.status IN ('POSTED', 'REVERSED')
                """, BigDecimal.class, ledgerAccountId, currencyCode);
        return balance == null ? BigDecimal.ZERO : balance;
    }

    @Transactional(readOnly = true)
    public boolean hasPendingCustomerEntries(UUID customerAccountId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM ledger_journal_entries e
                LEFT JOIN ledger_journal_entries origin ON origin.entry_id = e.reversal_of_entry_id
                WHERE e.status = 'DRAFT'
                  AND ((e.source_code = 'CUSTOMER_ACCOUNT' AND e.source_id = ?)
                    OR (origin.source_code = 'CUSTOMER_ACCOUNT' AND origin.source_id = ?))
                """, Integer.class, customerAccountId, customerAccountId);
        return count != null && count > 0;
    }

    @Transactional(readOnly = true)
    public BigDecimal customerAccountSubledgerBalance(UUID accountId, String currencyCode) {
        BigDecimal balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN side = 'CREDIT' THEN amount ELSE -amount END), 0)
                FROM customer_account_ledger_movements
                WHERE account_id = ? AND currency_code = ?
                """, BigDecimal.class, accountId, currencyCode);
        return balance == null ? BigDecimal.ZERO : balance;
    }

    @Transactional(readOnly = true)
    public BigDecimal customerAccountSubledgerBalanceAt(UUID accountId, String currencyCode, Instant atExclusive) {
        BigDecimal balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN m.side = 'CREDIT' THEN m.amount ELSE -m.amount END), 0)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND m.currency_code = ?
                  AND e.status IN ('POSTED', 'REVERSED') AND e.posted_at < ?
                """, BigDecimal.class, accountId, currencyCode, java.sql.Timestamp.from(atExclusive));
        return balance == null ? BigDecimal.ZERO : balance;
    }

    @Transactional(readOnly = true)
    public BigDecimal customerAccountDailyPostedAmount(UUID accountId, String currencyCode,
            LedgerLineSide side, Instant fromInclusive, Instant toExclusive) {
        BigDecimal amount = jdbc.queryForObject("""
                SELECT COALESCE(SUM(m.amount), 0)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND m.currency_code = ? AND m.side = ?
                  AND e.status = 'POSTED' AND e.posted_at >= ? AND e.posted_at < ?
                """, BigDecimal.class, accountId, currencyCode, side.name(),
                java.sql.Timestamp.from(fromInclusive), java.sql.Timestamp.from(toExclusive));
        return amount == null ? BigDecimal.ZERO : amount;
    }

    @Transactional(readOnly = true)
    public int customerAccountDailyPostedTransactionCount(UUID accountId, String currencyCode,
            Instant fromInclusive, Instant toExclusive) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT m.ledger_entry_id)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND m.currency_code = ?
                  AND e.status = 'POSTED' AND e.posted_at >= ? AND e.posted_at < ?
                """, Integer.class, accountId, currencyCode,
                java.sql.Timestamp.from(fromInclusive), java.sql.Timestamp.from(toExclusive));
        return count == null ? 0 : count;
    }

    /** Net effective usage in the bank month; posted reversals reduce the original movement. */
    @Transactional(readOnly = true)
    public BigDecimal customerAccountMonthlyEffectiveAmount(UUID accountId, String currencyCode,
            LedgerLineSide originalSide, Instant fromInclusive, Instant toExclusive) {
        BigDecimal amount = jdbc.queryForObject("""
                SELECT GREATEST(COALESCE(SUM(CASE
                    WHEN COALESCE(original_movement.side, m.side) = ?
                    THEN CASE WHEN e.reversal_of_entry_id IS NULL THEN m.amount ELSE -m.amount END
                    ELSE 0 END), 0), 0)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                LEFT JOIN customer_account_ledger_movements original_movement
                    ON original_movement.ledger_entry_id = e.reversal_of_entry_id
                WHERE m.account_id = ? AND m.currency_code = ? AND e.status = 'POSTED'
                  AND e.posted_at >= ? AND e.posted_at < ?
                """, BigDecimal.class, originalSide.name(), accountId, currencyCode,
                java.sql.Timestamp.from(fromInclusive), java.sql.Timestamp.from(toExclusive));
        return amount == null ? BigDecimal.ZERO : amount;
    }

    /** Counts only currently effective original postings; failed and reversed operations are excluded. */
    @Transactional(readOnly = true)
    public int customerAccountMonthlyEffectiveTransactionCount(UUID accountId, String currencyCode,
            Instant fromInclusive, Instant toExclusive) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT m.ledger_entry_id)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND m.currency_code = ? AND e.status = 'POSTED'
                  AND e.reversal_of_entry_id IS NULL
                  AND e.posted_at >= ? AND e.posted_at < ?
                  AND NOT EXISTS (
                      SELECT 1 FROM ledger_journal_entries reversal
                      WHERE reversal.reversal_of_entry_id = e.entry_id
                        AND reversal.status = 'POSTED')
                """, Integer.class, accountId, currencyCode,
                java.sql.Timestamp.from(fromInclusive), java.sql.Timestamp.from(toExclusive));
        return count == null ? 0 : count;
    }

    @Transactional(readOnly = true)
    public BigDecimal customerSubledgersTotal(UUID ledgerAccountId, String currencyCode) {
        BigDecimal balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN movement.side = 'CREDIT' THEN movement.amount ELSE -movement.amount END), 0)
                FROM customer_account_ledger_movements movement
                JOIN customer_accounts account ON account.account_id = movement.account_id
                WHERE account.ledger_control_account_id = ? AND movement.currency_code = ?
                """, BigDecimal.class, ledgerAccountId, currencyCode);
        return balance == null ? BigDecimal.ZERO : balance;
    }

    private LedgerAccountPostingSnapshot mapSnapshot(ResultSet rs, int row) throws SQLException {
        return new LedgerAccountPostingSnapshot(
                rs.getObject("entry_id", UUID.class), LedgerEntryStatus.valueOf(rs.getString("status")),
                rs.getString("currency_code"), rs.getString("source_code"), rs.getObject("source_id", UUID.class),
                rs.getObject("reversal_of_entry_id", UUID.class), rs.getObject("posted_by_user_id", UUID.class),
                rs.getTimestamp("posted_at").toInstant(), rs.getObject("account_id", UUID.class),
                LedgerLineSide.valueOf(rs.getString("side")), rs.getBigDecimal("amount"),
                rs.getInt("matching_line_count"));
    }
}
