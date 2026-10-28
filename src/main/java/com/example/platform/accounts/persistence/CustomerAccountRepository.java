package com.example.platform.accounts.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.math.BigDecimal;

import com.example.platform.accounts.domain.CustomerAccountLedgerMappingRecord;
import com.example.platform.accounts.domain.CustomerAccountLedgerMovementRecord;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.product.domain.AccountProductChannelLimitRecord;
import com.example.platform.accounts.product.domain.CustomerAccountProductSnapshot;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.accounts.domain.CustomerAccountStatementEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class CustomerAccountRepository {

    private final JdbcTemplate jdbc;

    public CustomerAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String nextAccountNumber() {
        return jdbc.queryForObject(
                "SELECT 'AC' || lpad(nextval('customer_account_number_seq')::text, 12, '0')",
                String.class);
    }

    public Optional<CustomerAccountLedgerMappingRecord> findMapping(CustomerType type, String currencyCode) {
        return jdbc.query("""
                SELECT account_type, currency_code, ledger_control_account_id, configured_by_user_id, configured_at
                FROM customer_account_ledger_mappings WHERE account_type = ? AND currency_code = ?
                """, mappingMapper(), type.name(), currencyCode).stream().findFirst();
    }

    public int insertMapping(CustomerAccountLedgerMappingRecord mapping) {
        return jdbc.update("""
                INSERT INTO customer_account_ledger_mappings(
                    account_type, currency_code, ledger_control_account_id, configured_by_user_id, configured_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, mapping.accountType().name(), mapping.currencyCode(), mapping.ledgerControlAccountId(),
                mapping.configuredByUserId(), Timestamp.from(mapping.configuredAt()));
    }

    public void insertAccount(CustomerAccountRecord account) {
        jdbc.update("""
                INSERT INTO customer_accounts(account_id, account_number, customer_profile_id, account_type,
                    product_id, opening_branch_id, current_branch_id, base_currency, ledger_control_account_id, status, open_workflow_request_id,
                    last_workflow_request_id, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, account.accountId(), account.accountNumber(), account.customerProfileId(),
                account.accountType().name(), account.productId(), account.openingBranchId(), account.currentBranchId(),
                account.baseCurrency(), account.ledgerControlAccountId(),
                account.status().name(), account.openWorkflowRequestId(), account.lastWorkflowRequestId(),
                account.createdByUserId(), Timestamp.from(account.createdAt()), Timestamp.from(account.updatedAt()));
    }

    public void insertProductSnapshot(CustomerAccountProductSnapshot snapshot) {
        jdbc.update("""
                INSERT INTO customer_account_product_snapshots(
                    snapshot_id, account_id, product_id, product_code, product_type,
                    name_en, name_ar, description_en, description_ar, minimum_balance,
                    maximum_balance, daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                    monthly_credit_limit, monthly_debit_limit, monthly_transaction_count_limit,
                    currency_code, customer_type, captured_at, captured_by_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, snapshot.snapshotId(), snapshot.accountId(), snapshot.productId(), snapshot.productCode(),
                snapshot.productType().name(), snapshot.nameEn(), snapshot.nameAr(), snapshot.descriptionEn(),
                snapshot.descriptionAr(), snapshot.minimumBalance(), snapshot.maximumBalance(), snapshot.dailyCreditLimit(),
                snapshot.dailyDebitLimit(), snapshot.dailyTransactionCountLimit(), snapshot.monthlyCreditLimit(),
                snapshot.monthlyDebitLimit(), snapshot.monthlyTransactionCountLimit(), snapshot.currencyCode(),
                snapshot.customerType().name(),
                Timestamp.from(snapshot.capturedAt()), snapshot.capturedByUserId());
    }

    public Optional<CustomerAccountProductSnapshot> findProductSnapshot(UUID accountId) {
        return jdbc.query("""
                SELECT snapshot_id, account_id, product_id, product_code, product_type,
                       name_en, name_ar, description_en, description_ar, minimum_balance,
                       maximum_balance, daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                       monthly_credit_limit, monthly_debit_limit, monthly_transaction_count_limit,
                       currency_code, customer_type, captured_at, captured_by_user_id
                FROM customer_account_product_snapshots
                WHERE account_id = ?
                """, (rs, row) -> new CustomerAccountProductSnapshot(
                        rs.getObject("snapshot_id", UUID.class), rs.getObject("account_id", UUID.class),
                        rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                        AccountProductType.valueOf(rs.getString("product_type")), rs.getString("name_en"),
                        rs.getString("name_ar"), rs.getString("description_en"), rs.getString("description_ar"),
                        rs.getBigDecimal("minimum_balance"), rs.getBigDecimal("maximum_balance"), rs.getBigDecimal("daily_credit_limit"),
                        rs.getBigDecimal("daily_debit_limit"), rs.getObject("daily_transaction_count_limit", Integer.class),
                        rs.getBigDecimal("monthly_credit_limit"), rs.getBigDecimal("monthly_debit_limit"),
                        rs.getObject("monthly_transaction_count_limit", Integer.class), rs.getString("currency_code"),
                        CustomerType.valueOf(rs.getString("customer_type")),
                        rs.getTimestamp("captured_at").toInstant(),
                        rs.getObject("captured_by_user_id", UUID.class)), accountId).stream().findFirst();
    }

    public void insertProductChannelLimitSnapshots(UUID accountId, UUID productId, UUID actorId, Instant capturedAt) {
        jdbc.update("""
                INSERT INTO customer_account_product_channel_branch_limit_snapshots(
                    snapshot_id, account_id, limit_id, product_id, channel_code, branch_id,
                    operation_type, daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                    captured_at, captured_by_user_id)
                SELECT gen_random_uuid(), ?, limit_id, product_id, channel_code, branch_id,
                       operation_type, daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                       ?, ?
                FROM account_product_channel_branch_limits
                WHERE product_id = ?
                """, accountId, Timestamp.from(capturedAt), actorId, productId);
    }

    public List<AccountProductChannelLimitRecord> findProductChannelLimitSnapshots(UUID accountId,
            String channelCode, UUID branchId, String operationType) {
        return jdbc.query("""
                SELECT snapshot_id AS limit_id, product_id, channel_code, branch_id, operation_type,
                       daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                       captured_by_user_id AS created_by_user_id, captured_at AS created_at,
                       captured_at AS updated_at
                FROM customer_account_product_channel_branch_limit_snapshots
                WHERE account_id = ? AND channel_code = ?
                  AND (branch_id = ? OR branch_id IS NULL)
                  AND operation_type IN (?, 'ANY')
                ORDER BY (branch_id IS NULL), (operation_type = 'ANY')
                """, (rs, row) -> new AccountProductChannelLimitRecord(
                        rs.getObject("limit_id", UUID.class), rs.getObject("product_id", UUID.class),
                        rs.getString("channel_code"), rs.getObject("branch_id", UUID.class),
                        rs.getString("operation_type"), rs.getBigDecimal("daily_credit_limit"),
                        rs.getBigDecimal("daily_debit_limit"),
                        rs.getObject("daily_transaction_count_limit", Integer.class),
                        rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()), accountId, channelCode, branchId, operationType);
    }

    public Optional<CustomerAccountRecord> findAccount(UUID accountId, boolean lock) {
        String sql = """
                SELECT a.account_id, a.account_number, a.customer_profile_id, p.identity_user_id AS owner_identity_user_id,
                       a.account_type, a.product_id, a.opening_branch_id, a.current_branch_id, a.base_currency,
                       a.ledger_control_account_id, a.status,
                       a.open_workflow_request_id, a.last_workflow_request_id, a.created_by_user_id,
                       a.created_at, a.updated_at
                FROM customer_accounts a
                JOIN customer_profiles p ON p.id = a.customer_profile_id
                WHERE a.account_id = ?
                """ + (lock ? " FOR UPDATE OF a" : "");
        return jdbc.query(sql, accountMapper(), accountId).stream().findFirst();
    }

    public List<CustomerAccountRecord> findAccountsForOwner(UUID ownerIdentityUserId) {
        return jdbc.query(accountListSql() + " WHERE p.identity_user_id = ? ORDER BY a.account_number",
                accountMapper(), ownerIdentityUserId);
    }

    public List<CustomerAccountRecord> findAllAccounts() {
        return jdbc.query(accountListSql() + " ORDER BY a.account_number", accountMapper());
    }

    private String accountListSql() {
        return """
                SELECT a.account_id, a.account_number, a.customer_profile_id, p.identity_user_id AS owner_identity_user_id,
                       a.account_type, a.product_id, a.opening_branch_id, a.current_branch_id, a.base_currency,
                       a.ledger_control_account_id, a.status,
                       a.open_workflow_request_id, a.last_workflow_request_id, a.created_by_user_id,
                       a.created_at, a.updated_at
                FROM customer_accounts a
                JOIN customer_profiles p ON p.id = a.customer_profile_id
                """;
    }

    public int insertWorkflowAction(UUID workflowRequestId, UUID accountId, String actionType, UUID actorId) {
        return jdbc.update("""
                INSERT INTO customer_account_workflow_actions(
                    workflow_request_id, account_id, action_type, applied_by_user_id)
                VALUES (?, ?, ?, ?)
                """, workflowRequestId, accountId, actionType, actorId);
    }

    public int updateStatus(UUID accountId, CustomerAccountStatus status, UUID workflowRequestId) {
        return jdbc.update("""
                UPDATE customer_accounts SET status = ?, last_workflow_request_id = ?
                WHERE account_id = ?
                """, status.name(), workflowRequestId, accountId);
    }

    public int assignProduct(UUID accountId, UUID productId) {
        return jdbc.update("""
                UPDATE customer_accounts
                SET product_id = ?
                WHERE account_id = ? AND product_id IS NULL AND status = 'PENDING_ACTIVATION'
                """, productId, accountId);
    }

    public int updateCurrentBranch(UUID accountId, UUID currentBranchId) {
        jdbc.execute("SET LOCAL app.account_branch_change_authorized = 'true'");
        return jdbc.update("""
                UPDATE customer_accounts
                SET current_branch_id = ?
                WHERE account_id = ? AND current_branch_id IS NOT NULL AND status <> 'CLOSED'
                """, currentBranchId, accountId);
    }

    public Optional<CustomerAccountLedgerMovementRecord> findMovementByLedgerEntry(UUID entryId) {
        return jdbc.query("""
                SELECT movement_id, account_id, ledger_entry_id, reversal_of_movement_id,
                       currency_code, side, amount
                FROM customer_account_ledger_movements WHERE ledger_entry_id = ?
                """, movementMapper(), entryId).stream().findFirst();
    }

    public List<CustomerAccountStatementEntry> findStatementPage(UUID accountId, Instant fromInclusive,
            Instant toExclusive, int page, int size) {
        return findStatementPage(accountId, fromInclusive, toExclusive, null, null, page, size);
    }

    public List<CustomerAccountStatementEntry> findStatementPage(UUID accountId, Instant fromInclusive,
            Instant toExclusive, String side, String entryStatus, int page, int size) {
        long offset = (long) page * size;
        StringBuilder sql = new StringBuilder("""
                SELECT m.movement_id, m.ledger_entry_id, m.reversal_of_movement_id, m.currency_code,
                       m.side, m.amount, e.posted_at, e.source_code, e.reason_code, e.reversal_of_entry_id
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND e.status IN ('POSTED', 'REVERSED')
                """);
        List<Object> parameters = new ArrayList<>();
        parameters.add(accountId);
        if (fromInclusive != null) {
            sql.append(" AND e.posted_at >= ?");
            parameters.add(Timestamp.from(fromInclusive));
        }
        if (toExclusive != null) {
            sql.append(" AND e.posted_at < ?");
            parameters.add(Timestamp.from(toExclusive));
        }
        if (side != null) {
            sql.append(" AND m.side = ?");
            parameters.add(side);
        }
        if (entryStatus != null) {
            sql.append(" AND m.reversal_of_movement_id IS "
                    + ("POSTED".equals(entryStatus) ? "NULL" : "NOT NULL"));
        }
        sql.append(" ORDER BY e.posted_at DESC, m.movement_id DESC LIMIT ? OFFSET ?");
        parameters.add(size);
        parameters.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> new CustomerAccountStatementEntry(
                        rs.getObject("movement_id", UUID.class), rs.getObject("ledger_entry_id", UUID.class),
                        rs.getObject("reversal_of_movement_id", UUID.class), rs.getString("currency_code"),
                        rs.getString("side"), rs.getBigDecimal("amount"), rs.getTimestamp("posted_at").toInstant(),
                        rs.getString("source_code"), rs.getString("reason_code"),
                        rs.getObject("reversal_of_entry_id", UUID.class)),
                parameters.toArray());
    }

    public long countStatementEntries(UUID accountId, Instant fromInclusive, Instant toExclusive) {
        return countStatementEntries(accountId, fromInclusive, toExclusive, null, null);
    }

    public long countStatementEntries(UUID accountId, Instant fromInclusive, Instant toExclusive,
            String side, String entryStatus) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND e.status IN ('POSTED', 'REVERSED')
                """);
        List<Object> parameters = new ArrayList<>();
        parameters.add(accountId);
        if (fromInclusive != null) {
            sql.append(" AND e.posted_at >= ?");
            parameters.add(Timestamp.from(fromInclusive));
        }
        if (toExclusive != null) {
            sql.append(" AND e.posted_at < ?");
            parameters.add(Timestamp.from(toExclusive));
        }
        if (side != null) {
            sql.append(" AND m.side = ?");
            parameters.add(side);
        }
        if (entryStatus != null) {
            sql.append(" AND m.reversal_of_movement_id IS "
                    + ("POSTED".equals(entryStatus) ? "NULL" : "NOT NULL"));
        }
        Long count = jdbc.queryForObject(sql.toString(), Long.class, parameters.toArray());
        return count == null ? 0 : count;
    }

    public BigDecimal statementBalanceBefore(UUID accountId, Instant instant) {
        return statementBalanceAt(accountId, instant);
    }

    public BigDecimal statementBalanceAt(UUID accountId, Instant exclusiveUpperBound) {
        BigDecimal balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN m.side = 'CREDIT' THEN m.amount ELSE -m.amount END), 0)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                WHERE m.account_id = ? AND e.status IN ('POSTED', 'REVERSED')
                  AND e.posted_at < ?
                """, BigDecimal.class, accountId, Timestamp.from(exclusiveUpperBound));
        return balance == null ? BigDecimal.ZERO : balance;
    }

    public int insertMovement(CustomerAccountLedgerMovementRecord movement) {
        return jdbc.update("""
                INSERT INTO customer_account_ledger_movements(
                    movement_id, account_id, ledger_entry_id, reversal_of_movement_id,
                    currency_code, side, amount)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, movement.movementId(), movement.accountId(), movement.ledgerEntryId(),
                movement.reversalOfMovementId(), movement.currencyCode(), movement.side(), movement.amount());
    }

    public boolean hasExistingMappingForControlAccount(UUID controlAccountId, String currencyCode) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_mappings
                WHERE ledger_control_account_id = ? AND currency_code = ?
                """, Integer.class, controlAccountId, currencyCode);
        return count != null && count > 0;
    }

    private RowMapper<CustomerAccountLedgerMappingRecord> mappingMapper() {
        return (rs, row) -> new CustomerAccountLedgerMappingRecord(
                CustomerType.valueOf(rs.getString("account_type")), rs.getString("currency_code"),
                rs.getObject("ledger_control_account_id", UUID.class),
                rs.getObject("configured_by_user_id", UUID.class), rs.getTimestamp("configured_at").toInstant());
    }

    private RowMapper<CustomerAccountRecord> accountMapper() {
        return this::mapAccount;
    }

    private CustomerAccountRecord mapAccount(ResultSet rs, int row) throws SQLException {
        return new CustomerAccountRecord(rs.getObject("account_id", UUID.class), rs.getString("account_number"),
                rs.getObject("customer_profile_id", UUID.class), rs.getObject("owner_identity_user_id", UUID.class),
                CustomerType.valueOf(rs.getString("account_type")), rs.getObject("product_id", UUID.class),
                rs.getObject("opening_branch_id", UUID.class), rs.getObject("current_branch_id", UUID.class),
                rs.getString("base_currency"),
                rs.getObject("ledger_control_account_id", UUID.class),
                CustomerAccountStatus.valueOf(rs.getString("status")),
                rs.getObject("open_workflow_request_id", UUID.class),
                rs.getObject("last_workflow_request_id", UUID.class),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private RowMapper<CustomerAccountLedgerMovementRecord> movementMapper() {
        return (rs, row) -> new CustomerAccountLedgerMovementRecord(
                rs.getObject("movement_id", UUID.class), rs.getObject("account_id", UUID.class),
                rs.getObject("ledger_entry_id", UUID.class), rs.getObject("reversal_of_movement_id", UUID.class),
                rs.getString("currency_code"), rs.getString("side"), rs.getBigDecimal("amount"));
    }
}
