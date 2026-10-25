package com.example.platform.accounts.product.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateAccountProductRequest(
        @NotBlank @Size(max = 160) String nameEn,
        @NotBlank @Size(max = 160) String nameAr,
        @Size(max = 10000) String descriptionEn,
        @Size(max = 10000) String descriptionAr) {
}
