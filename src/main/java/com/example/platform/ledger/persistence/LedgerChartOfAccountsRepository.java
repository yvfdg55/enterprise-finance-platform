package com.example.platform.ledger.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerChartOfAccountsRepository {

    private final JdbcTemplate jdbc;

    public LedgerChartOfAccountsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hasApprovedRelease() {
        Boolean found = jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1
                    FROM ledger_chart_of_accounts_releases
                    WHERE lifecycle_status = 'APPROVED'
                )
                """, Boolean.class);
        return Boolean.TRUE.equals(found);
    }
}
