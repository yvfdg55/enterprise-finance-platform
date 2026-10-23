package com.example.platform.workflow.api;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateWorkflowRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String policyCode,
        @NotNull UUID resourceId,
        UUID ownerUserId,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String reasonCode,
        @Min(1) @Max(43200) Integer expiresInMinutes) { }
