package com.example.platform.card.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.card.domain.ExperimentalCardRecord;
import com.example.platform.card.domain.ExperimentalCardStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ExperimentalCardRepository {
    private final JdbcTemplate jdbc;

    public ExperimentalCardRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public int insert(ExperimentalCardRecord card) {
        return jdbc.update("""
                INSERT INTO payment_cards(
                    card_id, customer_account_id, owner_identity_user_id, card_type, issuance_provider_code, card_reference, last_four,
                    currency_code, status, idempotency_key_hash, request_hash, issued_by_user_id,
                    issued_at, updated_at, cancelled_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, card.cardId(), card.customerAccountId(), card.ownerIdentityUserId(), card.cardType(),
                card.issuanceProviderCode(), card.cardReference(), card.lastFour(), card.currencyCode(), card.status().name(),
                card.idempotencyKeyHash(), card.requestHash(), card.issuedByUserId(), Timestamp.from(card.issuedAt()),
                Timestamp.from(card.updatedAt()), timestamp(card.cancelledAt()));
    }

    public Optional<ExperimentalCardRecord> findById(UUID cardId, boolean lock) {
        String sql = "SELECT card_id, customer_account_id, owner_identity_user_id, card_type, issuance_provider_code, card_reference, last_four, "
                + "currency_code, status, idempotency_key_hash, request_hash, issued_by_user_id, issued_at, updated_at, cancelled_at "
                + "FROM payment_cards WHERE card_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, this::map, cardId).stream().findFirst();
    }

    public Optional<ExperimentalCardRecord> findByIdempotencyHash(String hash) {
        return jdbc.query("SELECT card_id, customer_account_id, owner_identity_user_id, card_type, issuance_provider_code, card_reference, last_four, "
                + "currency_code, status, idempotency_key_hash, request_hash, issued_by_user_id, issued_at, updated_at, cancelled_at "
                + "FROM payment_cards WHERE idempotency_key_hash = ?", this::map, hash).stream().findFirst();
    }

    public int updateStatus(UUID cardId, ExperimentalCardStatus from, ExperimentalCardStatus to, Instant cancelledAt) {
        return jdbc.update("""
                UPDATE payment_cards SET status = ?, updated_at = CURRENT_TIMESTAMP, cancelled_at = ?
                WHERE card_id = ? AND status = ?
                """, to.name(), timestamp(cancelledAt), cardId, from.name());
    }

    public int insertLifecycleEvent(UUID cardId, ExperimentalCardStatus from, ExperimentalCardStatus to,
            String reasonCode, UUID actorId) {
        return jdbc.update("""
                INSERT INTO payment_card_lifecycle_events(event_id, card_id, from_status, to_status, reason_code, actor_user_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), cardId, from == null ? null : from.name(), to.name(), reasonCode, actorId);
    }

    private ExperimentalCardRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new ExperimentalCardRecord(rs.getObject("card_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class), rs.getObject("owner_identity_user_id", UUID.class),
                rs.getString("card_type"), rs.getString("issuance_provider_code"), rs.getString("card_reference"), rs.getString("last_four"),
                rs.getString("currency_code"), ExperimentalCardStatus.valueOf(rs.getString("status")),
                rs.getString("idempotency_key_hash"), rs.getString("request_hash"),
                rs.getObject("issued_by_user_id", UUID.class), instant(rs, "issued_at"), instant(rs, "updated_at"),
                instant(rs, "cancelled_at"));
    }

    private static Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
