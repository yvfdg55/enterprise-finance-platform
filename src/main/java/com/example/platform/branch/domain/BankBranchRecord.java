package com.example.platform.branch.domain;

import java.time.Instant;
import java.util.UUID;

public record BankBranchRecord(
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
}
