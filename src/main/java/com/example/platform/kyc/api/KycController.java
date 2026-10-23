package com.example.platform.kyc.api;

import java.util.List;
import java.util.UUID;

import com.example.platform.kyc.application.KycService;
import com.example.platform.kyc.domain.KycDocumentDecision;
import com.example.platform.kyc.domain.KycReviewReason;
import com.example.platform.kyc.provider.IdentityVerificationResult;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/kyc")
public class KycController {

    private final KycService service;

    public KycController(KycService service) {
        this.service = service;
    }

    @PostMapping("/cases")
    public ResponseEntity<KycCaseResponse> createCase(@Valid @RequestBody KycRequests.CreateCaseRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createCase(request.customerProfileId()));
    }

    @GetMapping("/cases/{caseId}")
    public KycCaseResponse getCase(@PathVariable UUID caseId) {
        return service.getCase(caseId);
    }

    @PostMapping("/cases/{caseId}/documents")
    public ResponseEntity<KycDocumentResponse> uploadDocument(
            @PathVariable UUID caseId,
            @RequestParam("documentTypeCode") String documentTypeCode,
            @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.uploadDocument(caseId, documentTypeCode, file));
    }

    @PostMapping("/cases/{caseId}/submit")
    public KycCaseResponse submitCase(@PathVariable UUID caseId) {
        return service.submitCase(caseId);
    }

    @PostMapping("/documents/{documentId}/process")
    public KycDocumentResponse processDocument(@PathVariable UUID documentId) {
        return service.processDocument(documentId);
    }

    @GetMapping("/cases/{caseId}/documents/{documentId}/content")
    public ResponseEntity<byte[]> readContent(@PathVariable UUID caseId, @PathVariable UUID documentId) {
        KycDocumentContent content = service.readDocumentContent(caseId, documentId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(content.mediaType()));
        headers.setContentDisposition(ContentDisposition.attachment().filename("kyc-document").build());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.setCacheControl(CacheControl.noStore());
        return new ResponseEntity<>(content.bytes(), headers, HttpStatus.OK);
    }

    @GetMapping("/reviews/pending")
    public List<KycDocumentResponse> pendingReviewQueue() {
        return service.pendingReviewQueue();
    }

    @PostMapping("/documents/{documentId}/review-recommendations")
    public ResponseEntity<KycReviewResponse> recommendDecision(
            @PathVariable UUID documentId,
            @Valid @RequestBody KycRequests.ReviewRecommendationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.recommendDocumentDecision(
                documentId, request.decision(), request.reason()));
    }

    @PostMapping("/reviews/{reviewId}/approve")
    public KycReviewResponse approveRecommendation(@PathVariable UUID reviewId) {
        return service.decideReview(reviewId, true);
    }

    @PostMapping("/reviews/{reviewId}/decline")
    public KycReviewResponse declineRecommendation(@PathVariable UUID reviewId) {
        return service.decideReview(reviewId, false);
    }

    @PostMapping("/cases/{caseId}/document-requests")
    public ResponseEntity<com.example.platform.kyc.domain.KycDocumentRequestRecord> requestDocument(
            @PathVariable UUID caseId,
            @Valid @RequestBody KycRequests.AdditionalDocumentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.requestAdditionalDocument(
                caseId, request.documentTypeCode(), request.reason()));
    }

    @PostMapping("/documents/{documentId}/identity-verification")
    public IdentityVerificationResult requestIdentityVerification(@PathVariable UUID documentId) {
        return service.requestIdentityVerification(documentId);
    }
}
