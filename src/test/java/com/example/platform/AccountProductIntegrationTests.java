package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.product.application.AccountProductService;
import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.ledger.domain.LedgerException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class AccountProductIntegrationTests {

    private static final String CURRENCY = "EGP";
    private static final String PRODUCT_PREFIX = "TEST_PRODUCT_";

    @Autowired private AccountProductService products;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;

    @BeforeEach
    void prepare() {
        SecurityContextHolder.clearContext();
        MDC.remove("traceId");
        deleteTestProducts();
        IdentityAuthorizationTestSupport.cleanUnreferencedIdentityFixtures(jdbc);
        UUID platformActor = actor(Set.of("ledger:currency:policy:manage"));
        currencies.configure(CURRENCY, 2, java.math.RoundingMode.HALF_UP);
        setActor(platformActor);
    }

    @AfterEach
    void clean() {
        MDC.remove("traceId");
        SecurityContextHolder.clearContext();
        deleteTestProducts();
    }

    @Test
    void createsDraftOnlyAndSupportsPagedReads() {
        UUID creator = actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.SAVINGS_ACCOUNT,
                "Savings", "توفير", "Personal savings", "مدخرات شخصية", BigDecimal.ZERO, null);

        assertEquals(AccountProductStatus.DRAFT, product.status());
        actor(Set.of("accounts:products:read"));
        assertEquals(product.productId(), products.get(product.productId()).productId());
        assertEquals(product.productId(), products.getByCode(product.productCode()).productId());
        assertEquals(1, products.list(AccountProductStatus.DRAFT, 0, 10).total());
        assertEquals(creator, product.createdByUserId());
    }

    @Test
    void requiresDistinctExplicitAuthoritiesForProductOperations() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);

        actor(Set.of("accounts:products:read"));
        assertEquals(product.productId(), products.get(product.productId()).productId());
        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        products.updateDetails(product.productId(), "Current Updated", "جاري محدث", null, null);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());
        actor(Set.of("accounts:products:suspend"));
        assertEquals(AccountProductStatus.SUSPENDED, products.suspend(product.productId()).status());
    }

    @Test
    void deniesProductOperationsWithoutTheExplicitAuthority() {
        actor(Set.of());
        assertThrows(AccessDeniedException.class, () -> products.create(code(),
                AccountProductType.CURRENT_ACCOUNT, "Current", "جاري", null, null, null, null));
    }

    @Test
    void rejectsActivationWithoutConfiguredCurrency() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);
        actor(Set.of("accounts:products:activate"));

        CustomerAccountException exception = assertThrows(CustomerAccountException.class,
                () -> products.activate(product.productId()));
        assertEquals("ACCOUNT_PRODUCT_CURRENCY_REQUIRED", exception.code());
    }

    @Test
    void rejectsCurrencyThatIsNotConfiguredInLedger() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);
        actor(Set.of("accounts:products:update"));

        LedgerException exception = assertThrows(LedgerException.class,
                () -> products.addCurrency(product.productId(), "ZZZ"));
        assertEquals("LEDGER_CURRENCY_POLICY_NOT_FOUND", exception.errorCode());
    }

    @Test
    void preventsDraftMutationAfterActivationAndDoesNotReactivateSuspendedProduct() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);
        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());

        actor(Set.of("accounts:products:update"));
        CustomerAccountException currencyImmutable = assertThrows(CustomerAccountException.class,
                () -> products.addCurrency(product.productId(), CURRENCY));
        assertEquals("ACCOUNT_PRODUCT_IMMUTABLE", currencyImmutable.code());
        CustomerAccountException immutable = assertThrows(CustomerAccountException.class,
                () -> products.updateDetails(product.productId(), "Changed", "مغير", null, null));
        assertEquals("ACCOUNT_PRODUCT_IMMUTABLE", immutable.code());

        actor(Set.of("accounts:products:suspend"));
        products.suspend(product.productId());
        actor(Set.of("accounts:products:activate"));
        CustomerAccountException invalidState = assertThrows(CustomerAccountException.class,
                () -> products.activate(product.productId()));
        assertEquals("ACCOUNT_PRODUCT_STATE_INVALID", invalidState.code());
    }

    @Test
    void updatesDailyLimitsOnlyWhileDraftAndAuditsTheChange() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);

        actor(Set.of("accounts:products:limits:update"));
        AccountProductRecord updated = products.updateDailyLimits(product.productId(),
                new BigDecimal("1000.00"), new BigDecimal("500.00"), 12);
        assertEquals(0, new BigDecimal("1000.00").compareTo(updated.dailyCreditLimit()));
        assertEquals(0, new BigDecimal("500.00").compareTo(updated.dailyDebitLimit()));
        assertEquals(12, updated.dailyTransactionCountLimit());
        assertEquals(1, eventCount("ACCOUNT_PRODUCT.LIMITS_UPDATED", product.productId()));

        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());
        actor(Set.of("accounts:products:limits:update"));
        CustomerAccountException immutable = assertThrows(CustomerAccountException.class,
                () -> products.updateDailyLimits(product.productId(), BigDecimal.ZERO, BigDecimal.ZERO, 1));
        assertEquals("ACCOUNT_PRODUCT_IMMUTABLE", immutable.code());
    }

    @Test
    void configuresChannelLimitWhileDraftAndFreezesItAfterActivation() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);

        actor(Set.of("accounts:products:channel-limits:update"));
        var limit = products.configureChannelLimit(product.productId(), "MOBILE", null, "DEBIT",
                null, new BigDecimal("250.00"), 3);
        assertEquals("MOBILE", limit.channelCode());
        assertEquals("DEBIT", limit.operationType());
        assertEquals(3, limit.dailyTransactionCountLimit());
        assertThrows(CustomerAccountException.class, () -> products.configureChannelLimit(product.productId(),
                "MOBILE", null, "DEBIT", null, BigDecimal.ONE, 1));

        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());
        actor(Set.of("accounts:products:channel-limits:update"));
        CustomerAccountException immutable = assertThrows(CustomerAccountException.class,
                () -> products.configureChannelLimit(product.productId(), "ATM", null, "ANY",
                        BigDecimal.TEN, null, null));
        assertEquals("ACCOUNT_PRODUCT_IMMUTABLE", immutable.code());
    }

    @Test
    void configuresMonthlyLimitsOnlyBeforeActivation() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);

        actor(Set.of("accounts:products:limits:update"));
        AccountProductRecord updated = products.updateLimits(product.productId(), null, null, null,
                new BigDecimal("10000.00"), new BigDecimal("5000.00"), 40);
        assertEquals(0, new BigDecimal("10000.00").compareTo(updated.monthlyCreditLimit()));
        assertEquals(0, new BigDecimal("5000.00").compareTo(updated.monthlyDebitLimit()));
        assertEquals(40, updated.monthlyTransactionCountLimit());

        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());
        actor(Set.of("accounts:products:limits:update"));
        CustomerAccountException immutable = assertThrows(CustomerAccountException.class,
                () -> products.updateLimits(product.productId(), null, null, null,
                        BigDecimal.ONE, null, null));
        assertEquals("ACCOUNT_PRODUCT_IMMUTABLE", immutable.code());
    }

    @Test
    void recordsCreationCurrencyAndLifecycleAuditEvents() {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);
        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        actor(Set.of("accounts:products:activate"));
        products.activate(product.productId());
        actor(Set.of("accounts:products:suspend"));
        products.suspend(product.productId());

        assertEquals(1, eventCount("ACCOUNT_PRODUCT.CREATED", product.productId()));
        assertEquals(1, eventCount("ACCOUNT_PRODUCT.CURRENCY_ADDED", product.productId()));
        assertEquals(1, eventCount("ACCOUNT_PRODUCT.ACTIVATED", product.productId()));
        assertEquals(1, eventCount("ACCOUNT_PRODUCT.SUSPENDED", product.productId()));
    }

    @Test
    void rollsBackProductCreationWhenMandatoryAuditFails() {
        actor(Set.of("accounts:products:create"));
        String productCode = code();
        MDC.put("traceId", "invalid trace id");

        assertThrows(IllegalStateException.class, () -> products.create(productCode,
                AccountProductType.CURRENT_ACCOUNT, "Current", "جاري", null, null, null, null));
        MDC.remove("traceId");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM account_products WHERE product_code = ?",
                Integer.class, productCode));
    }

    @Test
    void concurrentActivationAllowsOnlyOneTransition() throws Exception {
        actor(Set.of("accounts:products:create"));
        AccountProductRecord product = products.create(code(), AccountProductType.CURRENT_ACCOUNT,
                "Current", "جاري", null, null, null, null);
        actor(Set.of("accounts:products:update"));
        products.addCurrency(product.productId(), CURRENCY);
        UUID firstActor = actor(Set.of("accounts:products:activate"));
        UUID secondActor = actor(Set.of("accounts:products:activate"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(() -> activateConcurrently(firstActor, ready, start));
            Future<String> second = executor.submit(() -> activateConcurrently(secondActor, ready, start));
            ready.await();
            start.countDown();
            ArrayList<String> outcomes = new ArrayList<>(List.of(first.get(), second.get()));
            assertEquals(1, outcomes.stream().filter("SUCCESS"::equals).count());
            assertEquals(1, outcomes.stream().filter("ACCOUNT_PRODUCT_STATE_INVALID"::equals).count());
        } finally {
            executor.shutdownNow();
        }
    }

    private String activateConcurrently(UUID actorId, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        setActor(actorId);
        ready.countDown();
        start.await();
        try {
            products.activate(findProductId());
            return "SUCCESS";
        } catch (CustomerAccountException exception) {
            return exception.code();
        }
    }

    private UUID findProductId() {
        return jdbc.queryForObject("SELECT product_id FROM account_products WHERE product_code LIKE ?",
                UUID.class, PRODUCT_PREFIX + "%");
    }

    private UUID actor(Set<String> authorities) {
        return IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails, authorities);
    }

    private void setActor(UUID actorId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(actorId);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    private String code() {
        return PRODUCT_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private int eventCount(String eventType, UUID productId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events
                WHERE event_type = ? AND subject_type = 'ACCOUNT_PRODUCT' AND subject_id = ?
                """, Integer.class, eventType, productId);
    }

    private void deleteTestProducts() {
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("SET session_replication_role = 'replica'");
                try {
                    statement.executeUpdate("DELETE FROM customer_account_product_channel_branch_limit_snapshots "
                            + "WHERE product_id IN (SELECT product_id FROM account_products WHERE product_code LIKE '"
                            + PRODUCT_PREFIX + "%')");
                    statement.executeUpdate("DELETE FROM account_product_channel_branch_limits "
                            + "WHERE product_id IN (SELECT product_id FROM account_products WHERE product_code LIKE '"
                            + PRODUCT_PREFIX + "%')");
                    statement.executeUpdate("DELETE FROM account_product_currencies "
                            + "WHERE product_id IN (SELECT product_id FROM account_products WHERE product_code LIKE '"
                            + PRODUCT_PREFIX + "%')");
                    statement.executeUpdate("DELETE FROM account_products WHERE product_code LIKE '"
                            + PRODUCT_PREFIX + "%'");
                } finally {
                    statement.execute("SET session_replication_role = 'origin'");
                }
            }
            return null;
        });
    }
}
