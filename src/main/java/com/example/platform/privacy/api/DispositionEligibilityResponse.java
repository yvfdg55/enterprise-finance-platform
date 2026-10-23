package com.example.platform.privacy.api;

import java.util.UUID;

public record DispositionEligibilityResponse(UUID requestId, boolean eligibleForControlledFulfillment,
        String outcomeCode, boolean destructiveActionExecuted) {
}
