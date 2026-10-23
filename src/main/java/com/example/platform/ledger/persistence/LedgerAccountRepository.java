package com.example.platform.ledger.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerAccountRepository {

    private final JdbcTemplate jdbc;

    public LedgerAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(LedgerAccountRecord account) {
        jdbc.update("""
                INSERT INTO ledger_accounts(account_id, account_code, account_type, parent_account_id,
                    name_en, name_ar, active, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, account.accountId(), account.accountCode(), account.accountType().name(),
                account.parentAccountId(), account.nameEn(), account.nameAr(), account.active(),
                account.createdByUserId(), Timestamp.from(account.createdAt()));
    }

    public Optional<LedgerAccountRecord> findById(UUID accountId, boolean lock) {
        String sql = "SELECT * FROM ledger_accounts WHERE account_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, mapper(), accountId).stream().findFirst();
    }

    public Optional<LedgerAccountRecord> findByCode(String accountCode) {
        return jdbc.query("SELECT * FROM ledger_accounts WHERE account_code = ?", mapper(), accountCode)
                .stream().findFirst();
    }

    public List<LedgerAccountRecord> list() {
        return jdbc.query("SELECT * FROM ledger_accounts ORDER BY account_code", mapper());
    }

    public boolean hasChildren(UUID accountId) {
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM ledger_accounts WHERE parent_account_id = ?)",
                Boolean.class, accountId);
        return Boolean.TRUE.equals(found);
    }

    public boolean hasActiveChildren(UUID accountId) {
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM ledger_accounts WHERE parent_account_id = ? AND active = TRUE)",
                Boolean.class, accountId);
        return Boolean.TRUE.equals(found);
    }

    public boolean hasPostedEntries(UUID accountId) {
        Boolean found = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM ledger_journal_lines line
                    JOIN ledger_journal_entries entry ON entry.entry_id = line.entry_id
                    WHERE line.account_id = ? AND entry.status IN ('POSTED', 'REVERSED'))
                """, Boolean.class, accountId);
        return Boolean.TRUE.equals(found);
    }

    public boolean hasJournalEntries(UUID accountId) {
        Boolean found = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM ledger_journal_lines line
                    WHERE line.account_id = ?)
                """, Boolean.class, accountId);
        return Boolean.TRUE.equals(found);
    }

    public int deactivate(UUID accountId) {
        return jdbc.update("UPDATE ledger_accounts SET active = FALSE WHERE account_id = ? AND active = TRUE",
                accountId);
    }

    private RowMapper<LedgerAccountRecord> mapper() {
        return this::map;
    }

    private LedgerAccountRecord map(ResultSet result, int rowNumber) throws SQLException {
        return new LedgerAccountRecord(result.getObject("account_id", UUID.class),
                result.getString("account_code"), LedgerAccountType.valueOf(result.getString("account_type")),
                result.getObject("parent_account_id", UUID.class), result.getString("name_en"),
                result.getString("name_ar"), result.getBoolean("active"),
                result.getObject("created_by_user_id", UUID.class), result.getTimestamp("created_at").toInstant());
    }
}
