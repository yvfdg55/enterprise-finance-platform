package com.example.platform.branch.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.branch.domain.BankBranchRecord;
import com.example.platform.branch.domain.BankBranchStatus;

public record BankBranchResponse(
        UUID branchId,
        String branchCode,
        String nameEn,
        String nameAr,
        String regionEn,
        String regionAr,
        BankBranchStatus status,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {
    public static BankBranchResponse from(BankBranchRecord branch) {
        return new BankBranchResponse(branch.branchId(), branch.branchCode(), branch.nameEn(), branch.nameAr(),
                branch.regionEn(), branch.regionAr(), branch.status(), branch.createdByUserId(),
                branch.createdAt(), branch.updatedAt());
    }
}
