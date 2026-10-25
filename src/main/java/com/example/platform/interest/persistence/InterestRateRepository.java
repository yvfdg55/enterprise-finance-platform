package com.example.platform.interest.persistence;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.interest.domain.InterestAccrualRecord;
import com.example.platform.interest.domain.InterestRateTierRecord;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class InterestRateRepository {
    private final JdbcTemplate jdbc;

    public InterestRateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public InterestRateVersionRecord insertVersion(UUID productId, String currencyCode, String rateType,
            BigDecimal annualRate, String dayCountBasis, String accrualFrequency, LocalDate effectiveFrom,
            LocalDate effectiveTo, UUID actorId, List<InterestRateTierRecord> tiers) {
        Integer next = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version_no), 0) + 1 FROM account_product_interest_rate_versions
                WHERE product_id = ? AND currency_code = ?
                """, Integer.class, productId, currencyCode);
        UUID versionId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO account_product_interest_rate_versions(
                    rate_version_id, product_id, currency_code, version_no, rate_type, annual_rate,
                    day_count_basis, accrual_frequency, effective_from, effective_to, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, versionId, productId, currencyCode, next, rateType, annualRate, dayCountBasis,
                accrualFrequency, Date.valueOf(effectiveFrom), effectiveTo == null ? null : Date.valueOf(effectiveTo), actorId,
                Timestamp.from(now));
        for (InterestRateTierRecord tier : tiers) {
            jdbc.update("""
                    INSERT INTO account_product_interest_rate_tiers(
                        tier_id, rate_version_id, tier_order, lower_balance, upper_balance, annual_rate)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, tier.tierId(), versionId, tier.tierOrder(), tier.lowerBalance(), tier.upperBalance(), tier.annualRate());
        }
        return new InterestRateVersionRecord(versionId, productId, currencyCode, next, rateType, annualRate,
                dayCountBasis, accrualFrequency, effectiveFrom, effectiveTo, tiers, actorId, now);
    }

    @Transactional(readOnly = true)
    public Optional<InterestRateVersionRecord> findApplicable(UUID productId, String currencyCode, LocalDate date) {
        return jdbc.query("""
                SELECT rate_version_id, product_id, currency_code, version_no, rate_type, annual_rate,
                       day_count_basis, accrual_frequency, effective_from, effective_to, created_by_user_id, created_at
                FROM account_product_interest_rate_versions
                WHERE product_id = ? AND currency_code = ? AND effective_from <= ?
                  AND (effective_to IS NULL OR effective_to > ?)
                ORDER BY version_no DESC LIMIT 1
                """, (rs, row) -> {
                    UUID id = rs.getObject("rate_version_id", UUID.class);
                    List<InterestRateTierRecord> tiers = jdbc.query("""
                            SELECT tier_id, tier_order, lower_balance, upper_balance, annual_rate
                            FROM account_product_interest_rate_tiers WHERE rate_version_id = ? ORDER BY tier_order
                            """, (tr, tierRow) -> new InterestRateTierRecord(tr.getObject("tier_id", UUID.class),
                                    tr.getInt("tier_order"), tr.getBigDecimal("lower_balance"),
                                    tr.getBigDecimal("upper_balance"), tr.getBigDecimal("annual_rate")), id);
                    return new InterestRateVersionRecord(id, rs.getObject("product_id", UUID.class),
                            rs.getString("currency_code"), rs.getInt("version_no"), rs.getString("rate_type"),
                            rs.getBigDecimal("annual_rate"), rs.getString("day_count_basis"),
                            rs.getString("accrual_frequency"), rs.getDate("effective_from").toLocalDate(),
                            rs.getDate("effective_to") == null ? null : rs.getDate("effective_to").toLocalDate(),
                            tiers, rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant());
                }, productId, currencyCode, Date.valueOf(date), Date.valueOf(date)).stream().findFirst();
    }

    @Transactional
    public int insertSnapshot(UUID accountId, UUID productId, String currencyCode, InterestRateVersionRecord rate,
            UUID actorId, Instant capturedAt) {
        return jdbc.update("""
                INSERT INTO customer_account_interest_rate_snapshots(
                    snapshot_id, account_id, rate_version_id, product_id, currency_code, captured_at, captured_by_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (account_id, currency_code) DO NOTHING
                """, UUID.randomUUID(), accountId, rate.rateVersionId(), productId, currencyCode,
                Timestamp.from(capturedAt), actorId);
    }

    @Transactional(readOnly = true)
    public Optional<InterestSnapshot> findSnapshot(UUID accountId, String currencyCode) {
        return jdbc.query("""
                SELECT snapshot_id, account_id, rate_version_id, product_id, currency_code
                FROM customer_account_interest_rate_snapshots WHERE account_id = ? AND currency_code = ?
                """, (rs, row) -> new InterestSnapshot(rs.getObject("snapshot_id", UUID.class),
                        rs.getObject("account_id", UUID.class), rs.getObject("rate_version_id", UUID.class),
                        rs.getObject("product_id", UUID.class), rs.getString("currency_code")), accountId, currencyCode)
                .stream().findFirst();
    }

    @Transactional(readOnly = true)
    public Optional<InterestRateVersionRecord> findById(UUID rateVersionId) {
        return jdbc.query("""
                SELECT rate_version_id, product_id, currency_code, version_no, rate_type, annual_rate,
                       day_count_basis, accrual_frequency, effective_from, effective_to, created_by_user_id, created_at
                FROM account_product_interest_rate_versions WHERE rate_version_id = ?
                """, (rs, row) -> {
                    UUID id = rs.getObject("rate_version_id", UUID.class);
                    List<InterestRateTierRecord> tiers = jdbc.query("""
                            SELECT tier_id, tier_order, lower_balance, upper_balance, annual_rate
                            FROM account_product_interest_rate_tiers WHERE rate_version_id = ? ORDER BY tier_order
                            """, (tr, tierRow) -> new InterestRateTierRecord(tr.getObject("tier_id", UUID.class),
                                    tr.getInt("tier_order"), tr.getBigDecimal("lower_balance"),
                                    tr.getBigDecimal("upper_balance"), tr.getBigDecimal("annual_rate")), id);
                    return new InterestRateVersionRecord(id, rs.getObject("product_id", UUID.class),
                            rs.getString("currency_code"), rs.getInt("version_no"), rs.getString("rate_type"),
                            rs.getBigDecimal("annual_rate"), rs.getString("day_count_basis"),
                            rs.getString("accrual_frequency"), rs.getDate("effective_from").toLocalDate(),
                            rs.getDate("effective_to") == null ? null : rs.getDate("effective_to").toLocalDate(), tiers,
                            rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant());
                }, rateVersionId)
                .stream().findFirst();
    }

    @Transactional
    public Optional<InterestAccrualRecord> insertAccrual(InterestAccrualRecord accrual) {
        int inserted = jdbc.update("""
                INSERT INTO account_interest_accruals(
                    accrual_id, account_id, snapshot_id, currency_code, period_start, period_end, base_amount,
                    annual_rate, day_count_basis, day_count, interest_amount, status, calculated_at, calculated_by_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (account_id, currency_code, period_start, period_end) DO NOTHING
                """, accrual.accrualId(), accrual.accountId(), accrual.snapshotId(), accrual.currencyCode(),
                Date.valueOf(accrual.periodStart()), Date.valueOf(accrual.periodEnd()), accrual.baseAmount(), accrual.annualRate(),
                accrual.dayCountBasis(), accrual.dayCount(), accrual.interestAmount(), accrual.status(),
                Timestamp.from(accrual.calculatedAt()), accrual.calculatedByUserId());
        return inserted == 1 ? Optional.of(accrual) : Optional.empty();
    }

    public record InterestSnapshot(UUID snapshotId, UUID accountId, UUID rateVersionId,
            UUID productId, String currencyCode) {
    }
}
