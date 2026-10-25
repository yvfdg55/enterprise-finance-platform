package com.example.platform.compliance.api;

import java.util.UUID;

import com.example.platform.compliance.application.ComplianceService;
import com.example.platform.compliance.domain.ComplianceRecords;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/compliance")
public class ComplianceController {
    private final ComplianceService compliance;
    public ComplianceController(ComplianceService compliance) { this.compliance = compliance; }

    @PostMapping("/risk-assessments")
    @PreAuthorize("hasAuthority('compliance:risk:propose')")
    public ResponseEntity<ComplianceRecords.RiskAssessment> proposeRisk(@Valid @RequestBody ComplianceRequests.RiskProposal r) { return ResponseEntity.status(HttpStatus.CREATED).body(compliance.proposeRisk(r.customerProfileId(),r.riskLevel(),r.reasonCode())); }
    @PostMapping("/risk-assessments/{id}/decision")
    @PreAuthorize("hasAuthority('compliance:risk:approve')")
    public ComplianceRecords.RiskAssessment decideRisk(@PathVariable UUID id,@Valid @RequestBody ComplianceRequests.Decision r){return compliance.decideRisk(id,r.decisionCode());}
    @GetMapping("/risk-assessments/{id}")
    @PreAuthorize("hasAuthority('compliance:read')")
    public ComplianceRecords.RiskAssessment risk(@PathVariable UUID id){return compliance.risk(id);}

    @PostMapping("/review-cases")
    @PreAuthorize("hasAuthority('compliance:review:manage')")
    public ResponseEntity<ComplianceRecords.ReviewCase> openReview(@Valid @RequestBody ComplianceRequests.ReviewOpening r){return ResponseEntity.status(HttpStatus.CREATED).body(compliance.openReview(r.customerProfileId(),r.caseType(),r.reasonCode()));}
    @PostMapping("/review-cases/{id}/decision")
    @PreAuthorize("hasAuthority('compliance:review:manage')")
    public ComplianceRecords.ReviewCase decideReview(@PathVariable UUID id,@Valid @RequestBody ComplianceRequests.Decision r){return compliance.decideReview(id,r.decisionCode());}
    @GetMapping("/review-cases/{id}")
    @PreAuthorize("hasAuthority('compliance:read')")
    public ComplianceRecords.ReviewCase review(@PathVariable UUID id){return compliance.review(id);}

    @PostMapping("/restrictions")
    @PreAuthorize("hasAuthority('compliance:restriction:manage')")
    public ResponseEntity<ComplianceRecords.Restriction> placeRestriction(@Valid @RequestBody ComplianceRequests.RestrictionPlacement r){return ResponseEntity.status(HttpStatus.CREATED).body(compliance.placeRestriction(r.customerProfileId(),r.restrictionType(),r.reasonCode(),r.sourceReviewCaseId()));}
    @PostMapping("/restrictions/{id}/release")
    @PreAuthorize("hasAuthority('compliance:restriction:manage')")
    public ComplianceRecords.Restriction releaseRestriction(@PathVariable UUID id,@Valid @RequestBody ComplianceRequests.RestrictionRelease r){return compliance.releaseRestriction(id,r.reasonCode());}
    @GetMapping("/restrictions/{id}")
    @PreAuthorize("hasAuthority('compliance:read')")
    public ComplianceRecords.Restriction restriction(@PathVariable UUID id){return compliance.restriction(id);}
}
