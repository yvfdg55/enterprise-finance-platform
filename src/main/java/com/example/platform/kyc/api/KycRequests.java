package com.example.platform.kyc.api;

import java.util.UUID;

import com.example.platform.kyc.domain.KycDocumentDecision;
import com.example.platform.kyc.domain.KycReviewReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class KycRequests {

    private KycRequests() {
    }

    public record CreateCaseRequest(@NotNull UUID customerProfileId) {
    }

    public record ReviewRecommendationRequest(
            @NotNull KycDocumentDecision decision,
            @NotNull KycReviewReason reason) {
    }

    public record AdditionalDocumentRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Z0-9_]+") String documentTypeCode,
            @NotNull KycReviewReason reason) {
    }
}
