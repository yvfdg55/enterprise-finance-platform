package com.example.platform.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record IdentityLoginRequest(
        @NotBlank @Size(max = 128) String loginId,
        @NotBlank @Size(max = 128) String password) {
}
