package com.example.platform.accounts.product.api;

import java.util.UUID;

import com.example.platform.accounts.product.application.AccountProductService;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/account-products")
@Validated
public class AccountProductController {

    private final AccountProductService products;

    public AccountProductController(AccountProductService products) {
        this.products = products;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('accounts:products:create')")
    public ResponseEntity<AccountProductResponse> create(
            @Valid @RequestBody CreateAccountProductRequest request) {
        var product = request.dailyCreditLimit() == null && request.dailyDebitLimit() == null && request.dailyTransactionCountLimit() == null
                ? products.create(request.productCode(), request.productType(), request.nameEn(), request.nameAr(),
                        request.descriptionEn(), request.descriptionAr(), request.minimumBalance(), request.maximumBalance())
                : products.create(request.productCode(), request.productType(), request.nameEn(), request.nameAr(),
                        request.descriptionEn(), request.descriptionAr(), request.minimumBalance(), request.maximumBalance(),
                        request.dailyCreditLimit(), request.dailyDebitLimit());
        return ResponseEntity.status(HttpStatus.CREATED).body(AccountProductResponse.from(product));
    }

    @GetMapping("/{productId}")
    @PreAuthorize("hasAuthority('accounts:products:read')")
    public AccountProductResponse get(@PathVariable UUID productId) {
        return AccountProductResponse.from(products.get(productId));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('accounts:products:read')")
    public AccountProductPageResponse list(
            @RequestParam(required = false) AccountProductStatus status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return AccountProductPageResponse.from(products.list(status, page, size));
    }

    @PostMapping("/{productId}/currencies")
    @PreAuthorize("hasAuthority('accounts:products:update')")
    public AccountProductResponse addCurrency(@PathVariable UUID productId,
            @Valid @RequestBody AddAccountProductCurrencyRequest request) {
        return AccountProductResponse.from(products.addCurrency(productId, request.currencyCode()));
    }

    @PatchMapping("/{productId}")
    @PreAuthorize("hasAuthority('accounts:products:update')")
    public AccountProductResponse update(@PathVariable UUID productId,
            @Valid @RequestBody UpdateAccountProductRequest request) {
        return AccountProductResponse.from(products.updateDetails(productId, request.nameEn(), request.nameAr(),
                request.descriptionEn(), request.descriptionAr()));
    }

    @PutMapping("/{productId}/limits")
    @PreAuthorize("hasAuthority('accounts:products:limits:update')")
    public AccountProductResponse updateLimits(@PathVariable UUID productId,
            @Valid @RequestBody UpdateAccountProductLimitsRequest request) {
        return AccountProductResponse.from(products.updateLimits(productId, request.dailyCreditLimit(),
                request.dailyDebitLimit(), request.dailyTransactionCountLimit(), request.monthlyCreditLimit(),
                request.monthlyDebitLimit(), request.monthlyTransactionCountLimit()));
    }

    @PostMapping("/{productId}/channel-limits")
    @PreAuthorize("hasAuthority('accounts:products:channel-limits:update')")
    public com.example.platform.accounts.product.domain.AccountProductChannelLimitRecord configureChannelLimit(
            @PathVariable UUID productId,
            @Valid @RequestBody ConfigureAccountProductChannelLimitRequest request) {
        return products.configureChannelLimit(productId, request.channelCode(), request.branchId(),
                request.operationType(), request.dailyCreditLimit(), request.dailyDebitLimit(),
                request.dailyTransactionCountLimit());
    }

    @PutMapping("/{productId}/eligibility")
    @PreAuthorize("hasAuthority('accounts:products:eligibility:update')")
    public AccountProductResponse updateEligibility(@PathVariable UUID productId,
            @Valid @RequestBody UpdateAccountProductEligibilityRequest request) {
        return AccountProductResponse.from(products.replaceEligibleCustomerTypes(productId, request.customerTypes()));
    }

    @PostMapping("/{productId}/activate")
    @PreAuthorize("hasAuthority('accounts:products:activate')")
    public AccountProductResponse activate(@PathVariable UUID productId) {
        return AccountProductResponse.from(products.activate(productId));
    }

    @PostMapping("/{productId}/suspend")
    @PreAuthorize("hasAuthority('accounts:products:suspend')")
    public AccountProductResponse suspend(@PathVariable UUID productId) {
        return AccountProductResponse.from(products.suspend(productId));
    }
}
