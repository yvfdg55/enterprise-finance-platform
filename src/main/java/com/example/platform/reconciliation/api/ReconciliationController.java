package com.example.platform.reconciliation.api;

import java.util.Locale;

import com.example.platform.reconciliation.application.FinancialReconciliationService;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import com.example.platform.reconciliation.domain.ReconciliationRunSummary;
import com.example.platform.reconciliation.persistence.ReconciliationHistoryRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/reconciliation")
public class ReconciliationController {
    private final FinancialReconciliationService reconciliation;
    private final ReconciliationHistoryRepository history;

    public ReconciliationController(FinancialReconciliationService reconciliation,
            ReconciliationHistoryRepository history) {
        this.reconciliation = reconciliation;
        this.history = history;
    }

    @GetMapping("/financial")
    @PreAuthorize("hasAuthority('reconciliation:read')")
    public ReconciliationReport financial(@RequestParam(defaultValue = "en") String language) {
        Locale locale = language == null || language.isBlank() ? Locale.ENGLISH : Locale.forLanguageTag(language);
        ReconciliationReport report = reconciliation.reconcile(locale);
        history.save(report);
        return report;
    }

    @GetMapping("/history")
    @PreAuthorize("hasAuthority('reconciliation:read')")
    public java.util.List<ReconciliationRunSummary> history(
            @RequestParam(defaultValue = "50") int limit) {
        return history.latest(limit);
    }
}
