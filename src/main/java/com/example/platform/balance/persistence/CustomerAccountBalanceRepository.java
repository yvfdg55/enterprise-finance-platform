package com.example.platform.balance.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.balance.domain.CustomerAccountBalancePolicy;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation.ReservationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class CustomerAccountBalanceRepository {

    private final JdbcTemplate jdbc;

    public CustomerAccountBalanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<CustomerAccountBalancePolicy> findPolicy(UUID accountId) {
        return jdbc.query("""
                SELECT p.policy_id, p.account_id, p.version, p.negative_balance_allowed, p.overdraft_limit,
                       p.workflow_request_id, p.configured_by_user_id, p.created_at
                FROM customer_account_balance_policy_heads h
                JOIN customer_account_balance_policy_versions p
                  ON p.policy_id = h.policy_id AND p.account_id = h.account_id
                WHERE h.account_id = ?
                """, this::mapPolicy, accountId).stream().findFirst();
    }

    public Optional<CustomerAccountBalancePolicy> findPolicyForUpdate(UUID accountId) {
        return jdbc.query("""
                SELECT p.policy_id, p.account_id, p.version, p.negative_balance_allowed, p.overdraft_limit,
                       p.workflow_request_id, p.configured_by_user_id, p.created_at
                FROM customer_account_balance_policy_heads h
                JOIN customer_account_balance_policy_versions p
                  ON p.policy_id = h.policy_id AND p.account_id = h.account_id
                WHERE h.account_id = ? FOR UPDATE OF h
                """, this::mapPolicy, accountId).stream().findFirst();
    }

    public int currencyFractionDigits(String currencyCode) {
        Integer digits = jdbc.queryForObject(
                "SELECT fraction_digits FROM ledger_currency_policies WHERE currency_code = ?",
                Integer.class, currencyCode);
        return digits == null ? -1 : digits;
    }

    public int insertPolicy(CustomerAccountBalancePolicy policy) {
        return jdbc.update("""
                INSERT INTO customer_account_balance_policy_versions(
                    policy_id, account_id, version, negative_balance_allowed, overdraft_limit,
                    workflow_request_id, configured_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, policy.policyId(), policy.accountId(), policy.version(), policy.negativeBalanceAllowed(),
                policy.overdraftLimit(), policy.workflowRequestId(), policy.configuredByUserId(),
                Timestamp.from(policy.createdAt()));
    }

    public int advancePolicyHead(UUID accountId, UUID previousPolicyId, UUID nextPolicyId) {
        return jdbc.update("""
                UPDATE customer_account_balance_policy_heads SET policy_id = ?, updated_at = CURRENT_TIMESTAMP
                WHERE account_id = ? AND policy_id = ?
                """, nextPolicyId, accountId, previousPolicyId);
    }

    public Optional<CustomerAccountBalanceReservation> findReservation(UUID reservationId, boolean lock) {
        String sql = """
                SELECT reservation_id, account_id, amount, currency_code, reason_code, source_type, source_id,
                       status, created_by_user_id, created_at, expires_at, released_at, captured_at, expired_at,
                       capture_ledger_entry_id
                FROM customer_account_balance_reservations WHERE reservation_id = ?
                """ + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, this::mapReservation, reservationId).stream().findFirst();
    }

    public List<CustomerAccountBalanceReservation> findReservations(UUID accountId) {
        return jdbc.query("""
                SELECT reservation_id, account_id, amount, currency_code, reason_code, source_type, source_id,
                       status, created_by_user_id, created_at, expires_at, released_at, captured_at, expired_at,
                       capture_ledger_entry_id
                FROM customer_account_balance_reservations
                WHERE account_id = ?
                ORDER BY created_at DESC, reservation_id DESC
                """, this::mapReservation, accountId);
    }

    public int insertReservation(CustomerAccountBalanceReservation reservation) {
        return jdbc.update("""
                INSERT INTO customer_account_balance_reservations(
                    reservation_id, account_id, amount, currency_code, reason_code, source_type, source_id,
                    status, created_by_user_id, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, reservation.reservationId(), reservation.accountId(), reservation.amount(),
                reservation.currencyCode(), reservation.reasonCode(), reservation.sourceType(),
                reservation.sourceId(), reservation.status().name(), reservation.createdByUserId(),
                Timestamp.from(reservation.createdAt()), timestamp(reservation.expiresAt()));
    }

    public BigDecimal sumActiveReservations(UUID accountId, String currencyCode, Instant now) {
        BigDecimal total = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount), 0)
                FROM customer_account_balance_reservations
                WHERE account_id = ? AND currency_code = ? AND status = 'ACTIVE'
                  AND (expires_at IS NULL OR expires_at > ?)
                """, BigDecimal.class, accountId, currencyCode, Timestamp.from(now));
        return total == null ? BigDecimal.ZERO : total;
    }

    public List<UUID> findExpiredActive(UUID accountId, Instant now) {
        return jdbc.query("""
                SELECT reservation_id FROM customer_account_balance_reservations
                WHERE account_id = ? AND status = 'ACTIVE' AND expires_at IS NOT NULL AND expires_at <= ?
                ORDER BY expires_at, reservation_id FOR UPDATE
                """, (rs, row) -> rs.getObject(1, UUID.class), accountId, Timestamp.from(now));
    }

    public int expireReservation(UUID reservationId, Instant now) {
        return jdbc.update("""
                UPDATE customer_account_balance_reservations
                SET status = 'EXPIRED', expired_at = ?
                WHERE reservation_id = ? AND status = 'ACTIVE' AND expires_at <= ?
                """, Timestamp.from(now), reservationId, Timestamp.from(now));
    }

    public int releaseReservation(UUID reservationId, Instant now) {
        return jdbc.update("""
                UPDATE customer_account_balance_reservations
                SET status = 'RELEASED', released_at = ?
                WHERE reservation_id = ? AND status = 'ACTIVE'
                  AND (expires_at IS NULL OR expires_at > ?)
                """, Timestamp.from(now), reservationId, Timestamp.from(now));
    }

    public int captureReservation(UUID reservationId, UUID ledgerEntryId, Instant now) {
        return jdbc.update("""
                UPDATE customer_account_balance_reservations
                SET status = 'CAPTURED', captured_at = ?, capture_ledger_entry_id = ?
                WHERE reservation_id = ? AND status = 'ACTIVE'
                  AND (expires_at IS NULL OR expires_at > ?)
                """, Timestamp.from(now), ledgerEntryId, reservationId, Timestamp.from(now));
    }

    public boolean hasActiveReservations(UUID accountId, Instant now) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_balance_reservations
                WHERE account_id = ? AND status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > ?)
                """, Integer.class, accountId, Timestamp.from(now));
        return count != null && count > 0;
    }

    public int insertIdempotency(String keyHash, String operationType, String requestHash, UUID reservationId) {
        return jdbc.update("""
                INSERT INTO customer_account_balance_idempotency(key_hash, operation_type, request_hash, reservation_id)
                VALUES (?, ?, ?, ?) ON CONFLICT (key_hash) DO NOTHING
                """, keyHash, operationType, requestHash, reservationId);
    }

    public Optional<IdempotencyRecord> findIdempotencyForUpdate(String keyHash) {
        return jdbc.query("""
                SELECT key_hash, operation_type, request_hash, reservation_id
                FROM customer_account_balance_idempotency WHERE key_hash = ? FOR UPDATE
                """, (rs, row) -> new IdempotencyRecord(rs.getString("key_hash"), rs.getString("operation_type"),
                rs.getString("request_hash"), rs.getObject("reservation_id", UUID.class)), keyHash).stream().findFirst();
    }

    public int linkReservation(String keyHash, UUID reservationId) {
        return jdbc.update("""
                UPDATE customer_account_balance_idempotency SET reservation_id = ?
                WHERE key_hash = ? AND operation_type = 'RESERVE' AND reservation_id IS NULL
                """, reservationId, keyHash);
    }

    private CustomerAccountBalancePolicy mapPolicy(ResultSet rs, int row) throws SQLException {
        return new CustomerAccountBalancePolicy(rs.getObject("policy_id", UUID.class),
                rs.getObject("account_id", UUID.class), rs.getInt("version"),
                rs.getBoolean("negative_balance_allowed"), rs.getBigDecimal("overdraft_limit"),
                rs.getObject("workflow_request_id", UUID.class), rs.getObject("configured_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant());
    }

    private CustomerAccountBalanceReservation mapReservation(ResultSet rs, int row) throws SQLException {
        return new CustomerAccountBalanceReservation(rs.getObject("reservation_id", UUID.class),
                rs.getObject("account_id", UUID.class), rs.getBigDecimal("amount"), rs.getString("currency_code"),
                rs.getString("reason_code"), rs.getString("source_type"), rs.getObject("source_id", UUID.class),
                ReservationStatus.valueOf(rs.getString("status")), rs.getObject("created_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("released_at")), instant(rs.getTimestamp("captured_at")),
                instant(rs.getTimestamp("expired_at")), rs.getObject("capture_ledger_entry_id", UUID.class));
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record IdempotencyRecord(String keyHash, String operationType, String requestHash, UUID reservationId) {
    }
}
