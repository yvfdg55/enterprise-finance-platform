package com.example.platform.accounts.api;

import java.util.UUID;

public record CustomerAccountOpeningResponse(
        CustomerAccountResponse account,
        UUID approvedWorkflowRequestId) {
}
