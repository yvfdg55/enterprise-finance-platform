package com.example.platform.branch.api;

import java.util.List;
import java.util.UUID;

import com.example.platform.branch.application.BankBranchService;
import com.example.platform.branch.domain.BankBranchStatus;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/branches")
@Validated
public class BankBranchController {
    private final BankBranchService branches;

    public BankBranchController(BankBranchService branches) {
        this.branches = branches;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('branches:create')")
    public ResponseEntity<BankBranchResponse> create(@Valid @RequestBody CreateBankBranchRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(BankBranchResponse.from(branches.create(
                request.branchCode(), request.nameEn(), request.nameAr(), request.regionEn(), request.regionAr())));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('branches:read')")
    public List<BankBranchResponse> list(@RequestParam(required = false) BankBranchStatus status) {
        return branches.list(status).stream().map(BankBranchResponse::from).toList();
    }

    @GetMapping("/{branchId}")
    @PreAuthorize("hasAuthority('branches:read')")
    public BankBranchResponse get(@PathVariable UUID branchId) {
        return BankBranchResponse.from(branches.get(branchId));
    }

    @GetMapping("/by-code/{branchCode}")
    @PreAuthorize("hasAuthority('branches:read')")
    public BankBranchResponse getByCode(@PathVariable String branchCode) {
        return BankBranchResponse.from(branches.getByCode(branchCode));
    }

    @PatchMapping("/{branchId}")
    @PreAuthorize("hasAuthority('branches:update')")
    public BankBranchResponse update(@PathVariable UUID branchId,
            @Valid @RequestBody UpdateBankBranchRequest request) {
        return BankBranchResponse.from(branches.updateDetails(branchId, request.nameEn(), request.nameAr(),
                request.regionEn(), request.regionAr()));
    }

    @PostMapping("/{branchId}/activate")
    @PreAuthorize("hasAuthority('branches:activate')")
    public BankBranchResponse activate(@PathVariable UUID branchId) {
        return BankBranchResponse.from(branches.activate(branchId));
    }

    @PostMapping("/{branchId}/suspend")
    @PreAuthorize("hasAuthority('branches:suspend')")
    public BankBranchResponse suspend(@PathVariable UUID branchId) {
        return BankBranchResponse.from(branches.suspend(branchId));
    }

    @PostMapping("/{branchId}/reactivate")
    @PreAuthorize("hasAuthority('branches:activate')")
    public BankBranchResponse reactivate(@PathVariable UUID branchId) {
        return BankBranchResponse.from(branches.reactivate(branchId));
    }

    @PostMapping("/{branchId}/close")
    @PreAuthorize("hasAuthority('branches:close')")
    public BankBranchResponse close(@PathVariable UUID branchId) {
        return BankBranchResponse.from(branches.close(branchId));
    }
}
