package com.example.platform.branch.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateBankBranchRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{2,31}") String branchCode,
        @NotBlank @Size(max = 160) String nameEn,
        @NotBlank @Size(max = 160) String nameAr,
        @Size(max = 160) String regionEn,
        @Size(max = 160) String regionAr) {
}
