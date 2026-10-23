package com.example.platform.customer.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CompanyCustomerRequest(
        @NotBlank @Size(max = 200) String legalName,
        @Size(max = 200) String displayName) {
}
