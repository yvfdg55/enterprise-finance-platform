package com.example.platform.reporting.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.platform.reconciliation.application.FinancialReconciliationService;
import com.example.platform.reporting.domain.BankingReport;
import com.example.platform.reporting.domain.ReconciliationSummary;
import com.example.platform.reporting.domain.ReportSection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BankingReportingService {
    private static final ZoneId BANK_ZONE = ZoneId.of("Africa/Cairo");
    private final JdbcTemplate jdbc;
    private final FinancialReconciliationService reconciliation;

    public BankingReportingService(JdbcTemplate jdbc, FinancialReconciliationService reconciliation) {
        this.jdbc = jdbc; this.reconciliation = reconciliation;
    }

    @Transactional(readOnly = true)
    public BankingReport overview() {
        return new BankingReport(Instant.now(), BANK_ZONE.getId(), true, List.of(
                accounts(), products(), balances(), trialBalance(), operations(), limits(), interest(), fees()),
                reconciliationSummary());
    }

    private ReportSection accounts() {
        return grouped("accounts", "SELECT status, COUNT(*) AS count FROM customer_accounts GROUP BY status ORDER BY status");
    }
    private ReportSection products() {
        return grouped("products", "SELECT status, COUNT(*) AS count FROM account_products GROUP BY status ORDER BY status");
    }
    private ReportSection balances() {
        Map<String,String> metrics = new LinkedHashMap<>();
        for (var row : jdbc.queryForList("""
                SELECT currency_code, COUNT(DISTINCT account_id) AS accounts,
                       COALESCE(SUM(CASE WHEN side='CREDIT' THEN amount ELSE -amount END),0) AS balance
                FROM customer_account_ledger_movements GROUP BY currency_code ORDER BY currency_code
                """)) {
            String currency = String.valueOf(row.get("currency_code"));
            metrics.put(currency + ".accounts", String.valueOf(row.get("accounts")));
            metrics.put(currency + ".balance", String.valueOf(row.get("balance")));
        }
        return new ReportSection("balances", scalar("SELECT COUNT(DISTINCT account_id) FROM customer_account_ledger_movements"), metrics);
    }
    /**
     * Read-only trial balance from posted journal lines. No account classification or
     * sign convention is invented here: debit, credit, and debit-minus-credit are
     * exposed explicitly for the accounting reviewer.
     */
    private ReportSection trialBalance() {
        Map<String, String> metrics = new LinkedHashMap<>();
        long rows = 0;
        for (var row : jdbc.queryForList("""
                SELECT a.account_code, a.account_type, l.currency_code,
                       COALESCE(SUM(CASE WHEN l.side = 'DEBIT' THEN l.amount ELSE 0 END), 0) AS debit_total,
                       COALESCE(SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE 0 END), 0) AS credit_total,
                       COALESCE(SUM(CASE WHEN l.side = 'DEBIT' THEN l.amount ELSE -l.amount END), 0) AS net_debit
                FROM ledger_accounts a
                JOIN ledger_journal_lines l ON l.account_id = a.account_id
                JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
                WHERE e.status IN ('POSTED', 'REVERSED')
                GROUP BY a.account_code, a.account_type, l.currency_code
                ORDER BY a.account_code, l.currency_code
                """)) {
            String key = row.get("account_type") + "." + row.get("account_code") + "." + row.get("currency_code");
            metrics.put(key + ".debit", String.valueOf(row.get("debit_total")));
            metrics.put(key + ".credit", String.valueOf(row.get("credit_total")));
            metrics.put(key + ".debit_minus_credit", String.valueOf(row.get("net_debit")));
            rows++;
        }
        return new ReportSection("trial_balance", rows, metrics);
    }
    private ReportSection operations() {
        Map<String,String> metrics = new LinkedHashMap<>();
        for (var row : jdbc.queryForList("""
                SELECT status, currency_code, COUNT(*) AS count, COALESCE(SUM(amount),0) AS amount
                FROM transaction_engine_operations GROUP BY status, currency_code ORDER BY status, currency_code
                """)) {
            String key = row.get("status") + "." + row.get("currency_code");
            metrics.put(key + ".count", String.valueOf(row.get("count")));
            metrics.put(key + ".amount", String.valueOf(row.get("amount")));
        }
        return new ReportSection("operations", scalar("SELECT COUNT(*) FROM transaction_engine_operations"), metrics);
    }
    private ReportSection limits() {
        return new ReportSection("limits", scalar("SELECT COUNT(*) FROM account_product_channel_branch_limits"), Map.of(
                "configured", String.valueOf(scalar("SELECT COUNT(*) FROM account_product_channel_branch_limits")),
                "snapshots", String.valueOf(scalar("SELECT COUNT(*) FROM customer_account_product_channel_branch_limit_snapshots"))));
    }
    private ReportSection interest() {
        Map<String,String> metrics = new LinkedHashMap<>();
        for (var row : jdbc.queryForList("SELECT currency_code, COUNT(*) AS count, COALESCE(SUM(interest_amount),0) AS amount FROM account_interest_accruals GROUP BY currency_code ORDER BY currency_code")) {
            String key = String.valueOf(row.get("currency_code"));
            metrics.put(key + ".count", String.valueOf(row.get("count")));
            metrics.put(key + ".accrued_amount", String.valueOf(row.get("amount")));
        }
        return new ReportSection("interest_accruals", scalar("SELECT COUNT(*) FROM account_interest_accruals"), metrics);
    }
    private ReportSection fees() {
        return new ReportSection("fees", scalar("SELECT COUNT(*) FROM transaction_operation_fee_quotes"), Map.of(
                "fee_versions", String.valueOf(scalar("SELECT COUNT(*) FROM account_product_fee_versions")),
                "quotes", String.valueOf(scalar("SELECT COUNT(*) FROM transaction_operation_fee_quotes")),
                "quoted_amount", String.valueOf(scalarDecimal("SELECT COALESCE(SUM(fee_amount),0) FROM transaction_operation_fee_quotes")),
                "exemptions", String.valueOf(scalar("SELECT COUNT(*) FROM customer_account_fee_exemptions"))));
    }
    private ReportSection grouped(String name, String sql) {
        Map<String,String> metrics = new LinkedHashMap<>();
        long total = 0;
        for (var row : jdbc.queryForList(sql)) { long count = ((Number) row.get("count")).longValue(); metrics.put(String.valueOf(row.get("status")), String.valueOf(count)); total += count; }
        return new ReportSection(name, total, metrics);
    }
    private long scalar(String sql) { Long value = jdbc.queryForObject(sql, Long.class); return value == null ? 0 : value; }
    private BigDecimal scalarDecimal(String sql) { BigDecimal value = jdbc.queryForObject(sql, BigDecimal.class); return value == null ? BigDecimal.ZERO : value; }
    private ReconciliationSummary reconciliationSummary() {
        var report = reconciliation.reconcile(java.util.Locale.ENGLISH);
        return new ReconciliationSummary(report.cleanForEnabledRules(), report.enabledRuleCount(), report.findings().size(), report.blockedRuleIds());
    }
}
