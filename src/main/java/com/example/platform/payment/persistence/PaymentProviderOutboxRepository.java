package com.example.platform.payment.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.List;

import com.example.platform.payment.domain.PaymentProviderOutboxRecord;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentProviderOutboxRepository {
    private final JdbcTemplate jdbc;

    public PaymentProviderOutboxRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public int enqueue(UUID paymentId, String providerCode, String eventType, String idempotencyKeyHash,
            String payloadDigest) {
        Instant now = Instant.now();
        return jdbc.update("""
                INSERT INTO payment_provider_outbox(
                    outbox_id, payment_id, provider_code, event_type, idempotency_key_hash,
                    payload_digest, status, attempts, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, UUID.randomUUID(), paymentId, providerCode, eventType, idempotencyKeyHash,
                payloadDigest, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
    }

    public List<PaymentProviderOutboxRecord> claimDue(String providerCode, int limit) {
        List<PaymentProviderOutboxRecord> due = jdbc.query("""
                SELECT outbox_id, payment_id, provider_code, event_type, idempotency_key_hash, payload_digest,
                       status, attempts, next_attempt_at, last_attempt_at, sent_at, failure_code, created_at, updated_at
                FROM payment_provider_outbox
                WHERE provider_code = ? AND status IN ('PENDING', 'FAILED')
                  AND next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY next_attempt_at, created_at, outbox_id
                FOR UPDATE SKIP LOCKED
                LIMIT ?
                """, this::map, providerCode, limit);
        for (PaymentProviderOutboxRecord event : due) {
            jdbc.update("""
                    UPDATE payment_provider_outbox
                    SET status = 'CLAIMED', attempts = attempts + 1,
                        last_attempt_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                    WHERE outbox_id = ? AND status IN ('PENDING', 'FAILED')
                    """, event.outboxId());
        }
        return due.stream().map(event -> new PaymentProviderOutboxRecord(event.outboxId(), event.paymentId(),
                event.providerCode(), event.eventType(), event.idempotencyKeyHash(), event.payloadDigest(),
                "CLAIMED", event.attempts() + 1, event.nextAttemptAt(), Instant.now(), event.sentAt(),
                event.failureCode(), event.createdAt(), Instant.now())).toList();
    }

    private PaymentProviderOutboxRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new PaymentProviderOutboxRecord(rs.getObject("outbox_id", UUID.class),
                rs.getObject("payment_id", UUID.class), rs.getString("provider_code"), rs.getString("event_type"),
                rs.getString("idempotency_key_hash"), rs.getString("payload_digest"), rs.getString("status"),
                rs.getInt("attempts"), instant(rs, "next_attempt_at"), instant(rs, "last_attempt_at"),
                instant(rs, "sent_at"), rs.getString("failure_code"), instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.sql.Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
