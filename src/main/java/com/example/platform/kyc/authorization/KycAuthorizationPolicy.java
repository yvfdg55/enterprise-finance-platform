package com.example.platform.kyc.authorization;

import java.util.UUID;

import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.kyc.domain.KycDocumentRecord;
import com.example.platform.kyc.domain.KycReviewRecord;
import com.example.platform.kyc.persistence.KycRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("kycAuthorizationPolicy")
public class KycAuthorizationPolicy {

    private final CustomerProfileRepository customerProfiles;
    private final KycRepository kyc;
    private final PrivacyAuthorizationPolicy privacy;

    public KycAuthorizationPolicy(CustomerProfileRepository customerProfiles, KycRepository kyc,
            PrivacyAuthorizationPolicy privacy) {
        this.customerProfiles = customerProfiles;
        this.kyc = kyc;
        this.privacy = privacy;
    }

    public boolean canCreateCase(Authentication authentication, UUID customerProfileId) {
        UUID userId = userId(authentication);
        return privacy.mayAccess(authentication, "KYC_CASE")
                && has(authentication, "kyc:case:create:own") && userId != null
                && customerProfiles.existsByIdAndIdentityUser_Id(customerProfileId, userId);
    }

    public boolean canReadCase(Authentication authentication, UUID caseId) {
        UUID userId = userId(authentication);
        return privacy.mayAccess(authentication, "KYC_CASE")
                && ((has(authentication, "kyc:case:read:own") && userId != null && kyc.isApplicant(caseId, userId))
                        || has(authentication, "kyc:case:read:any"));
    }

    public boolean canSubmitCase(Authentication authentication, UUID caseId) {
        UUID userId = userId(authentication);
        return privacy.mayAccess(authentication, "KYC_CASE") && has(authentication, "kyc:case:submit:own")
                && userId != null && kyc.isApplicant(caseId, userId);
    }

    public boolean canUpload(Authentication authentication, UUID caseId) {
        UUID userId = userId(authentication);
        return privacy.mayAccess(authentication, "KYC_DOCUMENT") && has(authentication, "kyc:document:upload:own")
                && userId != null && kyc.isApplicant(caseId, userId);
    }

    public boolean canProcess(Authentication authentication, UUID documentId) {
        UUID userId = userId(authentication);
        if (!privacy.mayAccess(authentication, "KYC_DOCUMENT")) {
            return false;
        }
        if (has(authentication, "kyc:document:process")) {
            return true;
        }
        KycDocumentRecord document = kyc.findDocument(documentId).orElse(null);
        return has(authentication, "kyc:document:process:own") && userId != null && document != null
                && kyc.isApplicant(document.caseId(), userId);
    }

    public boolean canReadContent(Authentication authentication, UUID documentId) {
        UUID userId = userId(authentication);
        if (!privacy.mayAccess(authentication, "KYC_DOCUMENT")) {
            return false;
        }
        KycDocumentRecord document = kyc.findDocument(documentId).orElse(null);
        if (document == null) {
            return false;
        }
        return (has(authentication, "kyc:documents:read:any"))
                || (has(authentication, "kyc:documents:read:own") && userId != null
                        && kyc.isApplicant(document.caseId(), userId));
    }

    public boolean canReview(Authentication authentication, UUID documentId) {
        UUID userId = userId(authentication);
        if (!privacy.mayAccess(authentication, "KYC_DOCUMENT")) {
            return false;
        }
        KycDocumentRecord document = kyc.findDocument(documentId).orElse(null);
        return has(authentication, "kyc:document:review") && userId != null && document != null
                && !kyc.isApplicant(document.caseId(), userId);
    }

    public boolean canApprove(Authentication authentication, UUID reviewId) {
        UUID userId = userId(authentication);
        if (!privacy.mayAccess(authentication, "KYC_DOCUMENT")) {
            return false;
        }
        KycReviewRecord review = kyc.findReview(reviewId).orElse(null);
        return has(authentication, "kyc:decision:approve") && userId != null && review != null
                && review.approvalStatus() == KycReviewRecord.ApprovalStatus.PENDING
                && !userId.equals(review.applicantUserId()) && !userId.equals(review.reviewerUserId());
    }

    public boolean canRequestDocument(Authentication authentication, UUID caseId) {
        UUID userId = userId(authentication);
        return privacy.mayAccess(authentication, "KYC_CASE") && has(authentication, "kyc:document:request")
                && userId != null && !kyc.isApplicant(caseId, userId);
    }

    public boolean canTriggerVerification(Authentication authentication, UUID documentId) {
        UUID userId = userId(authentication);
        if (!privacy.mayAccess(authentication, "KYC_DOCUMENT")) {
            return false;
        }
        KycDocumentRecord document = kyc.findDocument(documentId).orElse(null);
        return has(authentication, "kyc:verification:trigger") && userId != null && document != null
                && !kyc.isApplicant(document.caseId(), userId);
    }

    public boolean canReadReviewQueue(Authentication authentication) {
        return has(authentication, "kyc:review:read") && privacy.mayAccess(authentication, "KYC_DOCUMENT");
    }

    private boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private UUID userId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            return null;
        }
        return principal.getUserId();
    }
}
