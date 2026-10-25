package com.example.platform;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.product.api.AccountProductController;
import com.example.platform.accounts.product.application.AccountProductService;
import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.privacy.application.PrivacyRedactor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AccountProductController.class)
@AutoConfigureMockMvc(addFilters = false)
class AccountProductControllerTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @MockBean private AccountProductService products;
    @MockBean private PrivacyRedactor privacyRedactor;

    @Test
    void createsProductThroughDtoWithoutAllowingClientStatus() throws Exception {
        UUID productId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        AccountProductRecord product = new AccountProductRecord(productId, "SAVINGS_EGP",
                AccountProductType.SAVINGS_ACCOUNT, "Savings", "توفير", null, null, Set.of(), Set.of(),
                BigDecimal.ZERO, null, null, null, null, AccountProductStatus.DRAFT, actorId, Instant.now(), Instant.now());
        when(products.create(eq("SAVINGS_EGP"), eq(AccountProductType.SAVINGS_ACCOUNT), eq("Savings"),
                eq("توفير"), eq(null), eq(null), eq(BigDecimal.ZERO), eq(null))).thenReturn(product);

        mockMvc.perform(post("/api/admin/account-products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productCode":"SAVINGS_EGP","productType":"SAVINGS_ACCOUNT",
                                 "nameEn":"Savings","nameAr":"توفير","minimumBalance":0,
                                 "status":"ACTIVE"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productId").value(productId.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void rejectsInvalidCreateRequestBeforeCallingService() throws Exception {
                mockMvc.perform(post("/api/admin/account-products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productCode":"bad code","productType":"CURRENT_ACCOUNT",
                                 "nameEn":"","nameAr":"جاري"}
                                """))
                .andExpect(status().isBadRequest());
        verify(products, never()).create(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void readsProductByUuidUsingResponseDto() throws Exception {
        UUID productId = UUID.randomUUID();
        AccountProductRecord product = new AccountProductRecord(productId, "CURRENT_EGP",
                AccountProductType.CURRENT_ACCOUNT, "Current", "جاري", null, null, Set.of("EGP"), Set.of(),
                null, null, null, null, null, AccountProductStatus.ACTIVE, UUID.randomUUID(), Instant.now(), Instant.now());
        when(products.get(productId)).thenReturn(product);

        mockMvc.perform(get("/api/admin/account-products/{productId}", productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productCode").value("CURRENT_EGP"))
                .andExpect(jsonPath("$.supportedCurrencies[0]").value("EGP"));
    }
}
