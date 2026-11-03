package com.example.platform.closing.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import com.example.platform.closing.domain.DailyClosureRunRecord;
import com.example.platform.closing.persistence.DailyClosureRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.reconciliation.application.FinancialReconciliationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DailyClosureService {
    private static final ZoneId BANK_ZONE = ZoneId.of("Africa/Cairo");
    private final DailyClosureRepository runs;
    private final JdbcTemplate jdbc;
    private final FinancialReconciliationService reconciliation;

    public DailyClosureService(DailyClosureRepository runs, JdbcTemplate jdbc,
            FinancialReconciliationService reconciliation) {
        this.runs = runs; this.jdbc = jdbc; this.reconciliation = reconciliation;
    }

    @Transactional
    public DailyClosureRunRecord start(LocalDate date) {
        require("operations:eod:start");
        if (date == null) throw new IllegalArgumentException("businessDate is required");
        Instant cutoff = date.plusDays(1).atStartOfDay(BANK_ZONE).toInstant();
        return runs.create(date, cutoff, actor());
    }

    @Transactional
    public DailyClosureRunRecord execute(UUID runId) {
        require("operations:eod:execute");
        DailyClosureRunRecord run = runs.find(runId, true).orElseThrow();
        if ("COMPLETED".equals(run.status())) return run;
        runs.start(runId);
        if (Instant.now().isBefore(run.cutoffAt())) {
            runs.fail(runId, "CUTOFF_NOT_REACHED");
            return runs.find(runId, false).orElseThrow();
        }
        try {
            step(runId, "PENDING_OPERATION_CHECK", () -> {
                long count = jdbc.queryForObject("SELECT COUNT(*) FROM transaction_engine_operations WHERE status IN ('INITIATED','PROCESSING') AND created_at < ?", Long.class, java.sql.Timestamp.from(run.cutoffAt()));
                return count == 0 ? "pending_operations=0" : "pending_operations=" + count;
            });
            step(runId, "RESERVATION_EXPIRY_CHECK", () -> {
                long count = jdbc.queryForObject("SELECT COUNT(*) FROM customer_account_balance_reservations WHERE status='ACTIVE' AND expires_at IS NOT NULL AND expires_at <= ?", Long.class, java.sql.Timestamp.from(run.cutoffAt()));
                return count == 0 ? "expired_active_reservations=0" : "expired_active_reservations=" + count;
            });
            step(runId, "TRIAL_BALANCE_CHECK", () -> trialBalanceEvidence(run.cutoffAt()));
            step(runId, "READ_ONLY_RECONCILIATION", () -> {
                var report = reconciliation.reconcile(java.util.Locale.ENGLISH);
                return report.cleanForEnabledRules() ? "findings=0" : "findings=" + report.findings().size();
            });
            runs.complete(runId);
        } catch (StepFailure failure) {
            runs.fail(runId, failure.code);
        }
        return runs.find(runId, false).orElseThrow();
    }

    private String trialBalanceEvidence(Instant cutoffAt) {
        var imbalances = jdbc.query("""
                SELECT l.currency_code,
                       COALESCE(SUM(CASE WHEN l.side = 'DEBIT' THEN l.amount ELSE 0 END), 0) AS debit_total,
                       COALESCE(SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE 0 END), 0) AS credit_total
                FROM ledger_journal_lines l
                JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
                WHERE e.status IN ('POSTED', 'REVERSED')
                  AND e.posted_at < ?
                GROUP BY l.currency_code
                HAVING COALESCE(SUM(CASE WHEN l.side = 'DEBIT' THEN l.amount ELSE 0 END), 0)
                    <> COALESCE(SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE 0 END), 0)
                ORDER BY l.currency_code
                """, (rs, row) -> rs.getString("currency_code") + ":debit="
                        + rs.getBigDecimal("debit_total") + ":credit=" + rs.getBigDecimal("credit_total"),
                java.sql.Timestamp.from(cutoffAt));
        return imbalances.isEmpty() ? "imbalanced_currencies=0" : "imbalanced_currencies=" + String.join(",", imbalances);
    }

    @Transactional(readOnly = true)
    public DailyClosureRunRecord get(UUID runId) { require("operations:eod:read"); return runs.find(runId, false).orElseThrow(); }

    private void step(UUID runId, String code, StepWork work) {
        DailyClosureRunRecord current = runs.find(runId, false).orElseThrow();
        var existing = current.steps().stream().filter(s -> s.stepCode().equals(code)).findFirst();
        if (existing.isPresent() && "COMPLETED".equals(existing.get().status())) return;
        runs.startStep(runId, code);
        try {
            String evidence = work.run();
            if (evidence.startsWith("pending_operations=") && !evidence.endsWith("=0")
                    || evidence.startsWith("expired_active_reservations=") && !evidence.endsWith("=0")
                    || evidence.startsWith("imbalanced_currencies=") && !"imbalanced_currencies=0".equals(evidence)
                    || evidence.startsWith("findings=") && !evidence.endsWith("=0")) {
                throw new StepFailure(code + "_NOT_CLEAR");
            }
            runs.completeStep(runId, code, evidence);
        } catch (StepFailure f) { runs.failStep(runId, code, f.code, f.code); throw f; }
    }
    private UUID actor() { return ((IdentityPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getUserId(); }
    private void require(String authority) { Authentication a=SecurityContextHolder.getContext().getAuthentication(); if(a==null || !(a.getPrincipal() instanceof IdentityPrincipal) || a.getAuthorities().stream().noneMatch(x->authority.equals(x.getAuthority()))) throw new AccessDeniedException("Forbidden"); }
    @FunctionalInterface private interface StepWork { String run(); }
    private static final class StepFailure extends RuntimeException { final String code; StepFailure(String code){this.code=code;} }
}
