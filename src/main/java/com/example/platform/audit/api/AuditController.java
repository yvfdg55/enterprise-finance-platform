package com.example.platform.audit.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.audit.application.AuditQueryService;
import com.example.platform.audit.domain.AuditSearchCriteria;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/audit/events")
@Validated
public class AuditController {

    private final AuditQueryService queryService;

    public AuditController(AuditQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('audit:events:read')")
    public AuditSearchResponse search(
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) UUID actorUserId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) String requestId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        var result = queryService.search(new AuditSearchCriteria(
                eventType, actorUserId, from, to, correlationId, requestId, page, size));
        return new AuditSearchResponse(result.events().stream().map(AuditEventResponse::from).toList(),
                result.total(), result.page(), result.size());
    }
}
