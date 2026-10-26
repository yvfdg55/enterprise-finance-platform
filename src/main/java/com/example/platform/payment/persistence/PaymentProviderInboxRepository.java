package com.example.platform.payment.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentProviderInboxRepository {
    public record InboxRecord(UUID inboxId, String providerCode, String providerEventId, UUID paymentId,
            String payloadDigest, String status, Instant receivedAt, Instant processedAt, String rejectionCode) {}

    private final JdbcTemplate jdbc;

    public PaymentProviderInboxRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<InboxRecord> find(String providerCode, String providerEventId) {
        return jdbc.query("""
                SELECT inbox_id, provider_code, provider_event_id, payment_id, payload_digest, status,
                       received_at, processed_at, rejection_code
                FROM payment_provider_inbox WHERE provider_code = ? AND provider_event_id = ?
                """, this::map, providerCode, providerEventId).stream().findFirst();
    }

    public int insert(InboxRecord record) {
        return jdbc.update("""
                INSERT INTO payment_provider_inbox(
                    inbox_id, provider_code, provider_event_id, payment_id, payload_digest, status, received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (provider_code, provider_event_id) DO NOTHING
                """, record.inboxId(), record.providerCode(), record.providerEventId(), record.paymentId(),
                record.payloadDigest(), record.status(), Timestamp.from(record.receivedAt()));
    }

    private InboxRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new InboxRecord(rs.getObject("inbox_id", UUID.class), rs.getString("provider_code"),
                rs.getString("provider_event_id"), rs.getObject("payment_id", UUID.class),
                rs.getString("payload_digest"), rs.getString("status"), instant(rs, "received_at"),
                instant(rs, "processed_at"), rs.getString("rejection_code"));
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
