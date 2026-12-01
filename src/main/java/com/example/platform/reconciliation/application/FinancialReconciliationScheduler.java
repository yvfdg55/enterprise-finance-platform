package com.example.platform.reconciliation.application;

import java.util.Locale;

import com.example.platform.reconciliation.domain.ReconciliationReport;
import com.example.platform.reconciliation.persistence.ReconciliationRunHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Optional operational trigger for the read-only reconciliation scan.
 *
 * <p>The scheduler is disabled unless explicitly enabled. It never repairs data,
 * posts ledger entries, changes reservations, or writes audit events.</p>
 */
@Component
@ConditionalOnProperty(name = "reconciliation.scheduler.enabled", havingValue = "true")
public class FinancialReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(FinancialReconciliationScheduler.class);

    private final FinancialReconciliationService reconciliation;
    private final ReconciliationRunHistoryRepository history;

    public FinancialReconciliationScheduler(FinancialReconciliationService reconciliation,
            ReconciliationRunHistoryRepository history) {
        this.reconciliation = reconciliation;
        this.history = history;
    }

    @Scheduled(fixedDelayString = "${reconciliation.scheduler.poll-interval:86400000}")
    public void runReadOnlyScan() {
        ReconciliationReport report = reconciliation.reconcile(Locale.ENGLISH);
        history.store(report);
        if (report.findings().isEmpty()) {
            log.info("Financial reconciliation completed cleanly: runId={}, enabledRules={}, queryCount={}",
                    report.reconciliationRunId(), report.enabledRuleCount(), report.queryCount());
            return;
        }
        log.warn("Financial reconciliation found discrepancies: runId={}, findings={}, enabledRules={}, queryCount={}",
                report.reconciliationRunId(), report.findings().size(), report.enabledRuleCount(), report.queryCount());
    }
}
