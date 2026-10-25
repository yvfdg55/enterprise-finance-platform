package com.example.platform.reporting.api;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import com.example.platform.reporting.application.BankingReportingService;
import com.example.platform.reporting.domain.BankingReport;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/reports/banking")
public class BankingReportingController {
    private final BankingReportingService reports;
    public BankingReportingController(BankingReportingService reports) { this.reports = reports; }

    @GetMapping
    @PreAuthorize("hasAuthority('reports:banking:read')")
    public BankingReport overview() { return reports.overview(); }

    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('reports:banking:export')")
    public ResponseEntity<byte[]> export() {
        BankingReport report = reports.overview();
        StringBuilder csv = new StringBuilder("section,metric,value\n");
        for (var section : report.sections()) {
            csv.append(csv(section.name())).append(",record_count,").append(section.recordCount()).append('\n');
            section.metrics().forEach((key,value) -> csv.append(csv(section.name())).append(',').append(csv(key)).append(',').append(csv(value)).append('\n'));
        }
        csv.append("reconciliation,clean_for_enabled_rules,").append(report.reconciliation().cleanForEnabledRules()).append('\n');
        csv.append("reconciliation,enabled_rule_count,").append(report.reconciliation().enabledRuleCount()).append('\n');
        csv.append("reconciliation,finding_count,").append(report.reconciliation().findingCount()).append('\n');
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename("banking-report.csv", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String csv(String value) {
        if (value == null) return "";
        String escaped = value.replace("\"", "\"\"");
        return escaped.matches(".*[\\,\\\"\\n].*") ? "\"" + escaped + "\"" : escaped;
    }
}
