package com.example.platform.reporting.domain;

import java.util.Map;

public record ReportSection(String name, long recordCount, Map<String, String> metrics) {
    public ReportSection { metrics = Map.copyOf(metrics); }
}
