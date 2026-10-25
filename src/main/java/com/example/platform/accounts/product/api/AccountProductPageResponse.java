package com.example.platform.accounts.product.api;

import java.util.List;

import com.example.platform.accounts.product.application.AccountProductService.AccountProductPage;

public record AccountProductPageResponse(
        List<AccountProductResponse> products,
        int page,
        int size,
        long total) {

    public static AccountProductPageResponse from(AccountProductPage result) {
        return new AccountProductPageResponse(result.products().stream()
                .map(AccountProductResponse::from)
                .toList(), result.page(), result.size(), result.total());
    }
}
