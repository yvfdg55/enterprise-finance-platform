package com.example.platform.privacy.api;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.example.platform.privacy.application.PrivacyGovernanceService;
import com.example.platform.privacy.application.PrivacyRequestService;
import com.example.platform.privacy.domain.DataClassification;
import com.example.platform.privacy.domain.PrivacyRequestStatus;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/privacy")
public class PrivacyController {

    private final PrivacyGovernanceService governance;
    private final PrivacyRequestService requests;

    public PrivacyController(PrivacyGovernanceService governance, PrivacyRequestService requests) {
        this.governance = governance;
        this.requests = requests;
    }

    @GetMapping("/categories")
    @PreAuthorize("hasAuthority('privacy:classification:manage')")
    public List<PrivacyCategoryResponse> listCategories() {
        return governance.listCategories().stream().map(PrivacyCategoryResponse::from).toList();
    }

    @PutMapping("/categories/{categoryCode}")
    @PreAuthorize("hasAuthority('privacy:classification:manage')")
    public PrivacyCategoryResponse updateClassification(@PathVariable String categoryCode,
            @Valid @RequestBody ClassificationUpdateRequest request) {
        return PrivacyCategoryResponse.from(governance.updateClassification(categoryCode, request.classification()));
    }

    @GetMapping("/retention-policies")
    @PreAuthorize("hasAuthority('privacy:retention:propose') or hasAuthority('privacy:retention:approve')")
    public List<RetentionPolicyResponse> listRetentionPolicies() {
        return governance.listRetentionPolicies().stream().map(RetentionPolicyResponse::from).toList();
    }

    @PostMapping("/retention-policies")
    @PreAuthorize("hasAuthority('privacy:retention:propose')")
    public ResponseEntity<RetentionPolicyResponse> proposePolicy(
            @Valid @RequestBody RetentionPolicyProposalRequest request) {
        RetentionPolicyResponse response = RetentionPolicyResponse.from(governance.proposeRetentionPolicy(request));
        return ResponseEntity.created(URI.create("/api/privacy/retention-policies/" + response.policyId()))
                .body(response);
    }

    @PostMapping("/retention-policies/{policyId}/approve")
    @PreAuthorize("hasAuthority('privacy:retention:approve')")
    public RetentionPolicyResponse approvePolicy(@PathVariable UUID policyId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return RetentionPolicyResponse.from(governance.approveRetentionPolicy(policyId, request.reasonCode()));
    }

    @PostMapping("/retention-policies/{policyId}/reject")
    @PreAuthorize("hasAuthority('privacy:retention:approve')")
    public RetentionPolicyResponse rejectPolicy(@PathVariable UUID policyId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return RetentionPolicyResponse.from(governance.rejectRetentionPolicy(policyId, request.reasonCode()));
    }

    @GetMapping("/legal-holds")
    @PreAuthorize("hasAuthority('privacy:holds:manage')")
    public List<LegalHoldResponse> listHolds(@RequestParam(defaultValue = "true") boolean activeOnly) {
        return governance.listLegalHolds(activeOnly).stream().map(LegalHoldResponse::from).toList();
    }

    @PostMapping("/legal-holds")
    @PreAuthorize("hasAuthority('privacy:holds:manage')")
    public ResponseEntity<LegalHoldResponse> placeHold(@Valid @RequestBody LegalHoldRequest request) {
        LegalHoldResponse response = LegalHoldResponse.from(governance.placeLegalHold(request));
        return ResponseEntity.created(URI.create("/api/privacy/legal-holds/" + response.holdId())).body(response);
    }

    @PostMapping("/legal-holds/{holdId}/release")
    @PreAuthorize("hasAuthority('privacy:holds:manage')")
    public LegalHoldResponse releaseHold(@PathVariable UUID holdId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return LegalHoldResponse.from(governance.releaseLegalHold(holdId, request.reasonCode()));
    }

    @PostMapping("/requests")
    @PreAuthorize("hasAuthority('privacy:requests:create')")
    public ResponseEntity<PrivacyRequestResponse> createRequest(@Valid @RequestBody PrivacyRequestCreate request) {
        PrivacyRequestResponse response = PrivacyRequestResponse.from(requests.create(request));
        return ResponseEntity.created(URI.create("/api/privacy/requests/" + response.requestId())).body(response);
    }

    @GetMapping("/requests")
    public PrivacyRequestSearchResponse listRequests(
            @RequestParam(required = false) PrivacyRequestStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PrivacyRequestService.PrivacyRequestPage result = requests.list(status, page, size);
        return new PrivacyRequestSearchResponse(result.requests().stream().map(PrivacyRequestResponse::from).toList(),
                result.total(), result.page(), result.size());
    }

    @GetMapping("/requests/{requestId}")
    public PrivacyRequestResponse getRequest(@PathVariable UUID requestId) {
        return PrivacyRequestResponse.from(requests.get(requestId));
    }

    @PostMapping("/requests/{requestId}/approve")
    @PreAuthorize("hasAuthority('privacy:requests:review')")
    public PrivacyRequestResponse approveRequest(@PathVariable UUID requestId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return PrivacyRequestResponse.from(requests.decide(requestId, true, request.reasonCode()));
    }

    @PostMapping("/requests/{requestId}/reject")
    @PreAuthorize("hasAuthority('privacy:requests:review')")
    public PrivacyRequestResponse rejectRequest(@PathVariable UUID requestId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return PrivacyRequestResponse.from(requests.decide(requestId, false, request.reasonCode()));
    }

    @PostMapping("/requests/{requestId}/cancel")
    public PrivacyRequestResponse cancelRequest(@PathVariable UUID requestId,
            @Valid @RequestBody PrivacyDecisionRequest request) {
        return PrivacyRequestResponse.from(requests.cancel(requestId, request.reasonCode()));
    }

    @PostMapping("/requests/{requestId}/record-fulfilment")
    @PreAuthorize("hasAuthority('privacy:requests:fulfill')")
    public PrivacyRequestResponse recordFulfilment(@PathVariable UUID requestId,
            @Valid @RequestBody PrivacyFulfillmentRequest request) {
        return PrivacyRequestResponse.from(requests.recordExternalFulfilment(requestId, request.fulfillmentCode()));
    }

    @PostMapping("/requests/{requestId}/disposition-check")
    @PreAuthorize("hasAuthority('privacy:requests:review') or hasAuthority('privacy:requests:fulfill')")
    public DispositionEligibilityResponse checkDisposition(@PathVariable UUID requestId) {
        return requests.checkDisposition(requestId);
    }
}
