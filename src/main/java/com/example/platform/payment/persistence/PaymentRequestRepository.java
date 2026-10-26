package com.example.platform.payment.persistence;

import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.payment.domain.PaymentRequestRecord;
import com.example.platform.payment.domain.PaymentRequestStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentRequestRepository {
    private final JdbcTemplate jdbc;

    public PaymentRequestRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public int insert(PaymentRequestRecord payment) {
        return jdbc.update("""
                INSERT INTO payment_requests(
                    payment_id, customer_account_id, operation_id, amount, currency_code, channel_code,
                    status, provider_code, provider_reference, idempotency_key_hash, request_hash,
                    created_by_user_id, created_at, updated_at, completed_at, failed_at, failure_code)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, payment.paymentId(), payment.customerAccountId(), payment.operationId(), payment.amount(),
                payment.currencyCode(), payment.channelCode(), payment.status().name(), payment.providerCode(),
                payment.providerReference(), payment.idempotencyKeyHash(), payment.requestHash(), payment.createdByUserId(),
                Timestamp.from(payment.createdAt()), Timestamp.from(payment.updatedAt()), timestamp(payment.completedAt()),
                timestamp(payment.failedAt()), payment.failureCode());
    }

    public Optional<PaymentRequestRecord> findById(UUID paymentId) {
        return jdbc.query("SELECT * FROM payment_requests WHERE payment_id = ?", this::map, paymentId)
                .stream().findFirst();
    }

    public Optional<PaymentRequestRecord> findByIdempotencyHash(String hash) {
        return jdbc.query("SELECT * FROM payment_requests WHERE idempotency_key_hash = ?", this::map, hash)
                .stream().findFirst();
    }

    private PaymentRequestRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new PaymentRequestRecord(rs.getObject("payment_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class), rs.getObject("operation_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getString("currency_code"), rs.getString("channel_code"),
                PaymentRequestStatus.valueOf(rs.getString("status")), rs.getString("provider_code"),
                rs.getString("provider_reference"), rs.getString("idempotency_key_hash"), rs.getString("request_hash"),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(), instant(rs, "completed_at"), instant(rs, "failed_at"),
                rs.getString("failure_code"));
    }

    private static Timestamp timestamp(java.time.Instant value) { return value == null ? null : Timestamp.from(value); }
    private static java.time.Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
