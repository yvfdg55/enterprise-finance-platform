package com.example.platform.fee.persistence;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.fee.domain.FeeQuoteRecord;
import com.example.platform.fee.domain.FeeVersionRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class FeeRepository {
    private final JdbcTemplate jdbc;
    public FeeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public FeeVersionRecord insertVersion(UUID productId, String currency, String channel, String type,
            BigDecimal fixed, BigDecimal rate, BigDecimal min, BigDecimal max, LocalDate from, LocalDate to, UUID actor) {
        Integer next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM account_product_fee_versions WHERE product_id=? AND currency_code=? AND channel_code IS NOT DISTINCT FROM ?", Integer.class, productId, currency, channel);
        UUID id = UUID.randomUUID(); Instant now = Instant.now();
        jdbc.update("""
            INSERT INTO account_product_fee_versions(fee_version_id,product_id,currency_code,channel_code,fee_type,fixed_amount,percentage_rate,minimum_amount,maximum_amount,version_no,effective_from,effective_to,created_by_user_id,created_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """, id, productId, currency, channel, type, fixed, rate, min, max, next, Date.valueOf(from), to == null ? null : Date.valueOf(to), actor, Timestamp.from(now));
        return new FeeVersionRecord(id, productId, currency, channel, type, fixed, rate, min, max, next, from, to, actor, now);
    }

    @Transactional(readOnly = true)
    public List<FeeVersionRecord> findApplicable(UUID accountId, String currency, String channel, LocalDate date) {
        return jdbc.query("""
            SELECT v.fee_version_id,v.product_id,v.currency_code,v.channel_code,v.fee_type,v.fixed_amount,v.percentage_rate,v.minimum_amount,v.maximum_amount,v.version_no,v.effective_from,v.effective_to,v.created_by_user_id,v.created_at
            FROM customer_account_fee_snapshots s JOIN account_product_fee_versions v ON v.fee_version_id=s.fee_version_id
            WHERE s.account_id=? AND s.currency_code=? AND (s.channel_code=? OR s.channel_code IS NULL)
              AND v.effective_from<=? AND (v.effective_to IS NULL OR v.effective_to>?)
            ORDER BY (s.channel_code IS NULL), v.version_no DESC
            """, (rs,row) -> new FeeVersionRecord(rs.getObject("fee_version_id",UUID.class),rs.getObject("product_id",UUID.class),rs.getString("currency_code"),rs.getString("channel_code"),rs.getString("fee_type"),rs.getBigDecimal("fixed_amount"),rs.getBigDecimal("percentage_rate"),rs.getBigDecimal("minimum_amount"),rs.getBigDecimal("maximum_amount"),rs.getInt("version_no"),rs.getDate("effective_from").toLocalDate(),rs.getDate("effective_to")==null?null:rs.getDate("effective_to").toLocalDate(),rs.getObject("created_by_user_id",UUID.class),rs.getTimestamp("created_at").toInstant()), accountId,currency,channel,Date.valueOf(date),Date.valueOf(date));
    }

    @Transactional(readOnly = true)
    public boolean isExempt(UUID accountId, UUID productId, String currency, String channel, LocalDate date) {
        Integer count = jdbc.queryForObject("""
            SELECT COUNT(*) FROM customer_account_fee_exemptions
            WHERE account_id=? AND product_id=? AND currency_code=?
              AND (channel_code=? OR channel_code IS NULL)
              AND effective_from<=? AND (effective_to IS NULL OR effective_to>?)
            """, Integer.class, accountId, productId, currency, channel, Date.valueOf(date), Date.valueOf(date));
        return count != null && count > 0;
    }

    @Transactional
    public int snapshotAccount(UUID accountId, UUID productId, UUID actor, Instant capturedAt) {
        return jdbc.update("""
            INSERT INTO customer_account_fee_snapshots(snapshot_id,account_id,fee_version_id,product_id,currency_code,channel_code,fee_type,fixed_amount,percentage_rate,minimum_amount,maximum_amount,captured_at,captured_by_user_id)
            SELECT gen_random_uuid(),?,fee_version_id,product_id,currency_code,channel_code,fee_type,fixed_amount,percentage_rate,minimum_amount,maximum_amount,?,?
            FROM account_product_fee_versions WHERE product_id=? AND effective_to IS NULL
            ON CONFLICT(account_id,fee_version_id) DO NOTHING
            """, accountId, Timestamp.from(capturedAt), actor, productId);
    }

    @Transactional
    public Optional<FeeQuoteRecord> insertQuote(FeeQuoteRecord q) {
        int n = jdbc.update("INSERT INTO transaction_operation_fee_quotes(quote_id,operation_id,account_id,fee_version_id,currency_code,base_amount,fee_amount,status,created_at,created_by_user_id) VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(operation_id) DO NOTHING", q.quoteId(),q.operationId(),q.accountId(),q.feeVersionId(),q.currencyCode(),q.baseAmount(),q.feeAmount(),q.status(),Timestamp.from(q.createdAt()),q.createdByUserId());
        return n == 1 ? Optional.of(q) : Optional.empty();
    }

    @Transactional
    public void insertExemption(UUID accountId, UUID productId, String currency, String channel,
            LocalDate from, LocalDate to, String reason, UUID approver) {
        jdbc.update("""
            INSERT INTO customer_account_fee_exemptions(exemption_id,account_id,product_id,currency_code,channel_code,effective_from,effective_to,reason_code,approved_by_user_id)
            VALUES(?,?,?,?,?,?,?,?,?)
            """, UUID.randomUUID(), accountId, productId, currency, channel, Date.valueOf(from),
            to == null ? null : Date.valueOf(to), reason, approver);
    }
}
