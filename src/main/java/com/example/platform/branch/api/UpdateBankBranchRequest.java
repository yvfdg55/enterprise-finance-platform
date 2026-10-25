package com.example.platform.branch.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateBankBranchRequest(
        @NotBlank @Size(max = 160) String nameEn,
        @NotBlank @Size(max = 160) String nameAr,
        @Size(max = 160) String regionEn,
        @Size(max = 160) String regionAr) {
}
