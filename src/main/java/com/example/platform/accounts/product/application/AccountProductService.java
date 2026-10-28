package com.example.platform.accounts.product.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductChannelLimitRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.accounts.product.persistence.AccountProductRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.customer.domain.CustomerType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountProductService {

    private static final String PRODUCT_SUBJECT = "ACCOUNT_PRODUCT";
    private static final String SOURCE = "ACCOUNTS";
    private static final int MAX_PAGE_SIZE = 100;

    private final AccountProductRepository products;
    private final LedgerCurrencyPolicyService currencyPolicies;
    private final AuditEventService auditEvents;

    public AccountProductService(AccountProductRepository products,
            LedgerCurrencyPolicyService currencyPolicies, AuditEventService auditEvents) {
        this.products = products;
        this.currencyPolicies = currencyPolicies;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public AccountProductRecord create(String productCode, AccountProductType productType,
            String nameEn, String nameAr, String descriptionEn, String descriptionAr,
            BigDecimal minimumBalance, BigDecimal maximumBalance) {
        return create(productCode, productType, nameEn, nameAr, descriptionEn, descriptionAr,
                minimumBalance, maximumBalance, null, null, null);
    }

    @Transactional
    public AccountProductRecord create(String productCode, AccountProductType productType,
            String nameEn, String nameAr, String descriptionEn, String descriptionAr,
            BigDecimal minimumBalance, BigDecimal maximumBalance, BigDecimal dailyCreditLimit,
            BigDecimal dailyDebitLimit) {
        return create(productCode, productType, nameEn, nameAr, descriptionEn, descriptionAr,
                minimumBalance, maximumBalance, dailyCreditLimit, dailyDebitLimit, null);
    }

    @Transactional
    public AccountProductRecord create(String productCode, AccountProductType productType,
            String nameEn, String nameAr, String descriptionEn, String descriptionAr,
            BigDecimal minimumBalance, BigDecimal maximumBalance, BigDecimal dailyCreditLimit,
            BigDecimal dailyDebitLimit, Integer dailyTransactionCountLimit) {
        UUID actorId = requireActor("accounts:products:create");
        validateDetails(productCode, productType, nameEn, nameAr, descriptionEn, descriptionAr,
                minimumBalance, maximumBalance, dailyCreditLimit, dailyDebitLimit, dailyTransactionCountLimit);
        Instant now = Instant.now();
        AccountProductRecord product = new AccountProductRecord(UUID.randomUUID(), productCode,
                productType, nameEn.trim(), nameAr.trim(), normalizeOptional(descriptionEn),
                normalizeOptional(descriptionAr), Set.of(), Set.of(), minimumBalance, maximumBalance, dailyCreditLimit, dailyDebitLimit, dailyTransactionCountLimit,
                AccountProductStatus.DRAFT, actorId, now, now);
        try {
            products.insert(product);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("ACCOUNT_PRODUCT_CONFLICT", "error.accounts.product_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.CREATED", SOURCE,
                product.productId(), PRODUCT_SUBJECT, product.productId(), null, null,
                AccountProductStatus.DRAFT.name(), AuditOutcome.SUCCESS, "PRODUCT_CREATED",
                "ACCOUNT_PRODUCT_CREATED"));
        return product;
    }

    @Transactional(readOnly = true)
    public AccountProductRecord get(UUID productId) {
        requireActor("accounts:products:read");
        return requireProduct(productId, false);
    }

    @Transactional(readOnly = true)
    public AccountProductRecord getByCode(String productCode) {
        requireActor("accounts:products:read");
        if (productCode == null || productCode.isBlank()) {
            throw notFound();
        }
        return products.findByCode(productCode).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public AccountProductPage list(AccountProductStatus status, int page, int size) {
        requireActor("accounts:products:read");
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw badRequest("ACCOUNT_PRODUCT_PAGE_INVALID", "error.accounts.product_page_invalid");
        }
        if (page > Integer.MAX_VALUE / size) {
            throw badRequest("ACCOUNT_PRODUCT_PAGE_INVALID", "error.accounts.product_page_invalid");
        }
        long total = products.count(status);
        int offset = Math.multiplyExact(page, size);
        return new AccountProductPage(products.findPage(status, size, offset), page, size, total);
    }

    @Transactional
    public AccountProductRecord addCurrency(UUID productId, String currencyCode) {
        UUID actorId = requireActor("accounts:products:update");
        validateCurrencyCode(currencyCode);
        currencyPolicies.requireConfigured(currencyCode);
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        try {
            products.addCurrency(productId, currencyCode);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("ACCOUNT_PRODUCT_CURRENCY_CONFLICT", "error.accounts.product_currency_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.CURRENCY_ADDED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, current.status().name(),
                current.status().name(), AuditOutcome.SUCCESS, "PRODUCT_CURRENCY_ADDED",
                "ACCOUNT_PRODUCT_CURRENCY_ADDED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord updateDetails(UUID productId, String nameEn, String nameAr,
            String descriptionEn, String descriptionAr) {
        UUID actorId = requireActor("accounts:products:update");
        validateText(nameEn, nameAr, descriptionEn, descriptionAr);
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        if (products.updateDetails(productId, nameEn.trim(), nameAr.trim(),
                normalizeOptional(descriptionEn), normalizeOptional(descriptionAr), Instant.now()) != 1) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.DETAILS_UPDATED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, current.status().name(),
                current.status().name(), AuditOutcome.SUCCESS, "PRODUCT_DETAILS_UPDATED",
                "ACCOUNT_PRODUCT_DETAILS_UPDATED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord updateDailyLimits(UUID productId, BigDecimal dailyCreditLimit,
            BigDecimal dailyDebitLimit, Integer dailyTransactionCountLimit) {
        UUID actorId = requireActor("accounts:products:limits:update");
        if ((dailyCreditLimit != null && dailyCreditLimit.signum() < 0)
                || (dailyDebitLimit != null && dailyDebitLimit.signum() < 0)
                || (dailyTransactionCountLimit != null && dailyTransactionCountLimit < 0)) {
            throw badRequest("ACCOUNT_PRODUCT_REQUEST_INVALID", "error.accounts.product_request_invalid");
        }
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        if (products.updateDailyLimits(productId, dailyCreditLimit, dailyDebitLimit,
                dailyTransactionCountLimit, Instant.now()) != 1) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.LIMITS_UPDATED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, current.status().name(), current.status().name(),
                AuditOutcome.SUCCESS, "PRODUCT_LIMITS_UPDATED", "ACCOUNT_PRODUCT_LIMITS_UPDATED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord updateLimits(UUID productId, BigDecimal dailyCreditLimit, BigDecimal dailyDebitLimit,
            Integer dailyTransactionCountLimit, BigDecimal monthlyCreditLimit, BigDecimal monthlyDebitLimit,
            Integer monthlyTransactionCountLimit) {
        AccountProductRecord current = updateDailyLimits(productId, dailyCreditLimit, dailyDebitLimit,
                dailyTransactionCountLimit);
        if ((monthlyCreditLimit != null && monthlyCreditLimit.signum() < 0)
                || (monthlyDebitLimit != null && monthlyDebitLimit.signum() < 0)
                || (monthlyTransactionCountLimit != null && monthlyTransactionCountLimit < 0)) {
            throw badRequest("ACCOUNT_PRODUCT_REQUEST_INVALID", "error.accounts.product_request_invalid");
        }
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        if (products.updateMonthlyLimits(productId, monthlyCreditLimit, monthlyDebitLimit,
                monthlyTransactionCountLimit, Instant.now()) != 1) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord replaceEligibleCustomerTypes(UUID productId, Set<CustomerType> customerTypes) {
        UUID actorId = requireActor("accounts:products:eligibility:update");
        if (customerTypes == null) {
            throw badRequest("ACCOUNT_PRODUCT_ELIGIBILITY_INVALID", "error.accounts.product_eligibility_invalid");
        }
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        products.replaceEligibleCustomerTypes(productId, customerTypes);
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.ELIGIBILITY_UPDATED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, current.status().name(), current.status().name(),
                AuditOutcome.SUCCESS, "PRODUCT_ELIGIBILITY_UPDATED", "ACCOUNT_PRODUCT_ELIGIBILITY_UPDATED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord activate(UUID productId) {
        UUID actorId = requireActor("accounts:products:activate");
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        if (current.supportedCurrencies().isEmpty()) {
            throw conflict("ACCOUNT_PRODUCT_CURRENCY_REQUIRED", "error.accounts.product_currency_required");
        }
        if (products.activate(productId, Instant.now()) != 1) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.ACTIVATED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, AccountProductStatus.DRAFT.name(),
                AccountProductStatus.ACTIVE.name(), AuditOutcome.SUCCESS, "PRODUCT_ACTIVATED",
                "ACCOUNT_PRODUCT_ACTIVATED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductRecord suspend(UUID productId) {
        UUID actorId = requireActor("accounts:products:suspend");
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.ACTIVE) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        if (products.suspend(productId, Instant.now()) != 1) {
            throw conflict("ACCOUNT_PRODUCT_STATE_INVALID", "error.accounts.product_state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.SUSPENDED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, AccountProductStatus.ACTIVE.name(),
                AccountProductStatus.SUSPENDED.name(), AuditOutcome.SUCCESS, "PRODUCT_SUSPENDED",
                "ACCOUNT_PRODUCT_SUSPENDED"));
        return products.find(productId, false).orElseThrow(this::notFound);
    }

    @Transactional
    public AccountProductChannelLimitRecord configureChannelLimit(UUID productId, String channelCode, UUID branchId,
            String operationType, BigDecimal dailyCreditLimit, BigDecimal dailyDebitLimit,
        Integer dailyTransactionCountLimit) {
        UUID actorId = requireActor("accounts:products:channel-limits:update");
        AccountProductRecord current = requireProduct(productId, true);
        if (current.status() != AccountProductStatus.DRAFT) {
            throw conflict("ACCOUNT_PRODUCT_IMMUTABLE", "error.accounts.product_immutable");
        }
        if (channelCode == null
                || !channelCode.matches("[A-Z_]{3,20}") || operationType == null
                || !operationType.matches("(CREDIT|DEBIT|ANY)")
                || (dailyCreditLimit == null && dailyDebitLimit == null && dailyTransactionCountLimit == null)
                || (dailyCreditLimit != null && dailyCreditLimit.signum() < 0)
                || (dailyDebitLimit != null && dailyDebitLimit.signum() < 0)
                || (dailyTransactionCountLimit != null && dailyTransactionCountLimit < 0)) {
            throw badRequest("ACCOUNT_PRODUCT_REQUEST_INVALID", "error.accounts.product_request_invalid");
        }
        Instant now = Instant.now();
        AccountProductChannelLimitRecord limit = new AccountProductChannelLimitRecord(UUID.randomUUID(), productId,
                channelCode, branchId, operationType, dailyCreditLimit, dailyDebitLimit,
                dailyTransactionCountLimit, actorId, now, now);
        try {
            products.insertChannelLimit(limit);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("ACCOUNT_PRODUCT_CHANNEL_LIMIT_CONFLICT", "error.accounts.channel_limit_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.CHANNEL_LIMIT_CONFIGURED", SOURCE,
                productId, PRODUCT_SUBJECT, productId, null, current.status().name(), current.status().name(),
                AuditOutcome.SUCCESS, "PRODUCT_CHANNEL_LIMIT_CONFIGURED", "ACCOUNT_PRODUCT_CHANNEL_LIMIT_CONFIGURED"));
        return limit;
    }

    private AccountProductRecord requireProduct(UUID productId, boolean lock) {
        if (productId == null) {
            throw notFound();
        }
        return products.find(productId, lock).orElseThrow(this::notFound);
    }

    private UUID requireActor(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || authentication.getAuthorities().stream()
                        .noneMatch(granted -> authority.equals(granted.getAuthority()))) {
            throw new AccessDeniedException("The required account-product authority is missing");
        }
        return ((IdentityPrincipal) authentication.getPrincipal()).getUserId();
    }

    private void validateDetails(String productCode, AccountProductType productType, String nameEn,
            String nameAr, String descriptionEn, String descriptionAr,
            BigDecimal minimumBalance, BigDecimal maximumBalance, BigDecimal dailyCreditLimit,
            BigDecimal dailyDebitLimit, Integer dailyTransactionCountLimit) {
        if (productCode == null || !productCode.matches("[A-Z][A-Z0-9_-]{0,63}") || productType == null
                || (minimumBalance != null && minimumBalance.signum() < 0)
                || (maximumBalance != null && (maximumBalance.signum() < 0
                        || (minimumBalance != null && maximumBalance.compareTo(minimumBalance) < 0)))
                || (dailyCreditLimit != null && dailyCreditLimit.signum() < 0)
                || (dailyDebitLimit != null && dailyDebitLimit.signum() < 0)
                || (dailyTransactionCountLimit != null && dailyTransactionCountLimit < 0)) {
            throw badRequest("ACCOUNT_PRODUCT_REQUEST_INVALID", "error.accounts.product_request_invalid");
        }
        validateText(nameEn, nameAr, descriptionEn, descriptionAr);
    }

    private void validateText(String nameEn, String nameAr, String descriptionEn, String descriptionAr) {
        if (nameEn == null || nameEn.isBlank() || nameAr == null || nameAr.isBlank()
                || (descriptionEn != null && descriptionEn.isBlank())
                || (descriptionAr != null && descriptionAr.isBlank())) {
            throw badRequest("ACCOUNT_PRODUCT_REQUEST_INVALID", "error.accounts.product_request_invalid");
        }
    }

    private void validateCurrencyCode(String currencyCode) {
        if (currencyCode == null || !currencyCode.matches("[A-Z]{3}")) {
            throw badRequest("ACCOUNT_PRODUCT_CURRENCY_INVALID", "error.accounts.product_currency_invalid");
        }
    }

    private String normalizeOptional(String value) {
        return value == null ? null : value.trim();
    }

    private CustomerAccountException notFound() {
        return new CustomerAccountException(HttpStatus.NOT_FOUND, "ACCOUNT_PRODUCT_NOT_FOUND",
                "error.accounts.product_not_found");
    }

    private CustomerAccountException badRequest(String code, String messageKey) {
        return new CustomerAccountException(HttpStatus.BAD_REQUEST, code, messageKey);
    }

    private CustomerAccountException conflict(String code, String messageKey) {
        return new CustomerAccountException(HttpStatus.CONFLICT, code, messageKey);
    }

    public record AccountProductPage(List<AccountProductRecord> products, int page, int size, long total) {
    }
}
