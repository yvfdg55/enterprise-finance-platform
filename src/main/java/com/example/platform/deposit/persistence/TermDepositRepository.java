package com.example.platform.deposit.persistence;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

import com.example.platform.deposit.domain.TermDepositRecord;
import com.example.platform.deposit.domain.TermDepositStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TermDepositRepository {
    private final JdbcTemplate jdbc;

    public TermDepositRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public int insert(TermDepositRecord deposit) {
        return jdbc.update("""
                INSERT INTO term_deposits(
                    deposit_id, customer_account_id, owner_identity_user_id, rate_version_id, principal_amount,
                    annual_rate, day_count_basis, currency_code, term_days, start_date, maturity_date, status,
                    funding_state, idempotency_key_hash, request_hash, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNFUNDED', ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, deposit.depositId(), deposit.customerAccountId(), deposit.ownerIdentityUserId(), deposit.rateVersionId(),
                deposit.principalAmount(), deposit.annualRate(), deposit.dayCountBasis(), deposit.currencyCode(),
                deposit.termDays(), Date.valueOf(deposit.startDate()), Date.valueOf(deposit.maturityDate()),
                deposit.status().name(), deposit.idempotencyKeyHash(), deposit.requestHash(), deposit.createdByUserId(),
                Timestamp.from(deposit.createdAt()), Timestamp.from(deposit.updatedAt()));
    }

    public Optional<TermDepositRecord> findById(UUID depositId) {
        return findById(depositId, false);
    }

    public Optional<TermDepositRecord> findById(UUID depositId, boolean lock) {
        return jdbc.query("SELECT * FROM term_deposits WHERE deposit_id = ?" + (lock ? " FOR UPDATE" : ""),
                this::map, depositId).stream().findFirst();
    }

    public Optional<TermDepositRecord> findByIdempotencyHash(String hash) {
        return jdbc.query("SELECT * FROM term_deposits WHERE idempotency_key_hash = ?", this::map, hash).stream().findFirst();
    }

    public int markFunded(UUID depositId) {
        return jdbc.update("""
                UPDATE term_deposits SET status = 'ACTIVE', funding_state = 'FUNDED', updated_at = CURRENT_TIMESTAMP
                WHERE deposit_id = ? AND status = 'DRAFT' AND funding_state = 'UNFUNDED'
                """, depositId);
    }

    public int markMatured(UUID depositId) {
        return jdbc.update("""
                UPDATE term_deposits SET status = 'MATURED', updated_at = CURRENT_TIMESTAMP
                WHERE deposit_id = ? AND status = 'ACTIVE' AND funding_state = 'FUNDED'
                """, depositId);
    }

    public int markCancelled(UUID depositId) {
        return jdbc.update("""
                UPDATE term_deposits SET status = 'CANCELLED', updated_at = CURRENT_TIMESTAMP
                WHERE deposit_id = ? AND status = 'ACTIVE' AND funding_state = 'FUNDED'
                """, depositId);
    }

    public List<TermDepositRecord> lockDueActive(int limit) {
        return jdbc.query("""
                SELECT * FROM term_deposits
                WHERE status = 'ACTIVE' AND funding_state = 'FUNDED' AND maturity_date <= CURRENT_DATE
                ORDER BY maturity_date, deposit_id
                LIMIT ? FOR UPDATE SKIP LOCKED
                """, this::map, limit);
    }

    private TermDepositRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new TermDepositRecord(rs.getObject("deposit_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class), rs.getObject("owner_identity_user_id", UUID.class),
                rs.getObject("rate_version_id", UUID.class), rs.getBigDecimal("principal_amount"),
                rs.getBigDecimal("annual_rate"), rs.getString("day_count_basis"), rs.getString("currency_code"),
                rs.getInt("term_days"), rs.getDate("start_date").toLocalDate(), rs.getDate("maturity_date").toLocalDate(),
                TermDepositStatus.valueOf(rs.getString("status")), rs.getString("idempotency_key_hash"),
                rs.getString("request_hash"), rs.getObject("created_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }
}
