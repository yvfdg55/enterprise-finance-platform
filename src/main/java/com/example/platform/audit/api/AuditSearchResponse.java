package com.example.platform.audit.api;

import java.util.List;

public record AuditSearchResponse(List<AuditEventResponse> events, long total, int page, int size) {
    public AuditSearchResponse {
        events = List.copyOf(events);
    }
}
