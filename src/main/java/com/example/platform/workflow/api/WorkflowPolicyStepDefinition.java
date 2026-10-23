package com.example.platform.workflow.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record WorkflowPolicyStepDefinition(
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9:_-]{0,95}") String approverAuthority) { }
