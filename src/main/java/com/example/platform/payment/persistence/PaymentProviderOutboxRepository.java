package com.example.platform.payment.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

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
}
