package com.example.platform.reconciliation.api;

import java.util.Locale;

import com.example.platform.reconciliation.application.FinancialReconciliationService;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/reconciliation")
public class ReconciliationController {
    private final FinancialReconciliationService reconciliation;

    public ReconciliationController(FinancialReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    @GetMapping("/financial")
    @PreAuthorize("hasAuthority('reconciliation:read')")
    public ReconciliationReport financial(@RequestParam(defaultValue = "en") String language) {
        Locale locale = language == null || language.isBlank() ? Locale.ENGLISH : Locale.forLanguageTag(language);
        return reconciliation.reconcile(locale);
    }
}
