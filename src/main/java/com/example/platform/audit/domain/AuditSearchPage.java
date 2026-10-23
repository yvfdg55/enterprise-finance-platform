package com.example.platform.audit.domain;

import java.util.List;

public record AuditSearchPage(List<AuditEventRecord> events, long total, int page, int size) {
    public AuditSearchPage {
        events = List.copyOf(events);
    }
}
