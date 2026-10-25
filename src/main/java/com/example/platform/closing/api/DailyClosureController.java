package com.example.platform.closing.api;

import java.util.UUID;

import com.example.platform.closing.application.DailyClosureService;
import com.example.platform.closing.domain.DailyClosureRunRecord;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/daily-closures")
public class DailyClosureController {
    private final DailyClosureService closures;
    public DailyClosureController(DailyClosureService closures) { this.closures = closures; }

    @PostMapping
    @PreAuthorize("hasAuthority('operations:eod:start')")
    public ResponseEntity<DailyClosureRunRecord> start(@Valid @RequestBody StartDailyClosureRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(closures.start(request.businessDate()));
    }
    @PostMapping("/{runId}/execute")
    @PreAuthorize("hasAuthority('operations:eod:execute')")
    public DailyClosureRunRecord execute(@PathVariable UUID runId) { return closures.execute(runId); }
    @GetMapping("/{runId}")
    @PreAuthorize("hasAuthority('operations:eod:read')")
    public DailyClosureRunRecord get(@PathVariable UUID runId) { return closures.get(runId); }
}
