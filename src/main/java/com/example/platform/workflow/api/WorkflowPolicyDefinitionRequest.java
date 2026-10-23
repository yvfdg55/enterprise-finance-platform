package com.example.platform.workflow.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record WorkflowPolicyDefinitionRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String policyCode,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_.-]{0,63}") String requestType,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_.-]{0,63}") String resourceType,
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9:_-]{0,95}") String requesterAuthority,
        @NotNull @Min(1) @Max(43200) Integer defaultExpiryMinutes,
        boolean enabled,
        @NotEmpty @Size(max = 10) List<@Valid WorkflowPolicyStepDefinition> approvalSteps) { }
