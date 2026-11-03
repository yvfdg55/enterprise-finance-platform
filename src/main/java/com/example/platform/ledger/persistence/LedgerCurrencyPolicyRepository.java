package com.example.platform.ledger.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;

import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import java.math.RoundingMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerCurrencyPolicyRepository {

    private final JdbcTemplate jdbc;

    public LedgerCurrencyPolicyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<LedgerCurrencyPolicy> find(String currencyCode) {
        return jdbc.query("SELECT * FROM ledger_currency_policies WHERE currency_code = ?",
                mapper(), currencyCode).stream().findFirst();
    }

    public boolean hasApprovedReference(String currencyCode, int fractionDigits) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM ledger_currency_reference_catalog
                WHERE currency_code = ?
                  AND fraction_digits = ?
                  AND lifecycle_status = 'APPROVED'
                """, Integer.class, currencyCode, fractionDigits);
        return count != null && count == 1;
    }

    public int insert(LedgerCurrencyPolicy policy) {
        return jdbc.update("""
                INSERT INTO ledger_currency_policies(currency_code, fraction_digits, rounding_mode,
                    configured_by_user_id, configured_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (currency_code) DO NOTHING
                """, policy.currencyCode(), policy.fractionDigits(), policy.roundingMode().name(),
                policy.configuredByUserId(), Timestamp.from(policy.configuredAt()));
    }

    private RowMapper<LedgerCurrencyPolicy> mapper() {
        return (result, rowNumber) -> map(result);
    }

    private LedgerCurrencyPolicy map(ResultSet result) throws SQLException {
        return new LedgerCurrencyPolicy(result.getString("currency_code").trim(),
                result.getInt("fraction_digits"), RoundingMode.valueOf(result.getString("rounding_mode")),
                result.getObject("configured_by_user_id", java.util.UUID.class),
                result.getTimestamp("configured_at").toInstant());
    }
}
