package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.example.platform.deposit.persistence.TermDepositRepository;
import com.example.platform.identity.domain.IdentityUserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class TermDepositRepositoryConcurrencyIntegrationTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TermDepositRepository deposits;
    @Autowired private PlatformTransactionManager transactionManager;

    private UUID userId;
    private UUID profileId;
    private UUID workflowPolicyId;
    private UUID workflowRequestId;
    private UUID activationWorkflowId;
    private UUID ledgerAccountId;
    private UUID customerAccountId;
    private UUID productId;
    private UUID rateVersionId;
    private UUID depositId;

    @BeforeEach
    void createFixture() {
        userId = UUID.randomUUID();
        profileId = UUID.randomUUID();
        workflowPolicyId = UUID.randomUUID();
        workflowRequestId = UUID.randomUUID();
        activationWorkflowId = UUID.randomUUID();
        ledgerAccountId = UUID.randomUUID();
        customerAccountId = UUID.randomUUID();
        productId = UUID.randomUUID();
        rateVersionId = UUID.randomUUID();
        depositId = UUID.randomUUID();

        transaction(() -> {
        jdbc.update("INSERT INTO identity_users(id, status) VALUES (?, ?)", userId, IdentityUserStatus.ACTIVE.name());
        jdbc.update("INSERT INTO ledger_currency_policies(currency_code, fraction_digits, rounding_mode, configured_by_user_id) "
                + "VALUES ('USD', 2, 'HALF_UP', ?) ON CONFLICT (currency_code) DO NOTHING", userId);
        List<UUID> existingMappings = jdbc.query(
                "SELECT ledger_control_account_id FROM customer_account_ledger_mappings WHERE account_type = 'INDIVIDUAL' AND currency_code = 'USD'",
                (rs, row) -> rs.getObject(1, UUID.class));
        if (existingMappings.isEmpty()) {
            jdbc.update("INSERT INTO ledger_accounts(account_id, account_code, account_type, name_en, name_ar, created_by_user_id) "
                    + "VALUES (?, ?, 'ASSET', 'Deposit fixture', 'اختبار وديعة', ?)",
                    ledgerAccountId, "TD" + compactId(ledgerAccountId), userId);
            jdbc.update("INSERT INTO customer_account_ledger_mappings(account_type, currency_code, ledger_control_account_id, configured_by_user_id) "
                    + "VALUES ('INDIVIDUAL', 'USD', ?, ?)", ledgerAccountId, userId);
        } else {
            ledgerAccountId = existingMappings.getFirst();
        }
        jdbc.update("INSERT INTO customer_profiles(id, identity_user_id, customer_type, profile_status) "
                + "VALUES (?, ?, 'INDIVIDUAL', 'ACTIVE')", profileId, userId);
        jdbc.update("INSERT INTO workflow_policies(policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes) "
                + "VALUES (?, ?, 'ACCOUNT_OPEN', 'CUSTOMER_PROFILE', 'accounts:open:own', 60)",
                workflowPolicyId, "TD_FIXTURE_" + compactId(workflowPolicyId));
        jdbc.update("INSERT INTO account_products(product_id, product_code, product_type, name_en, name_ar, status, created_by_user_id) "
                + "VALUES (?, ?, 'CURRENT_ACCOUNT', 'Fixture current account', 'حساب اختبار', 'DRAFT', ?)",
                productId, "TD_PROD_" + compactId(productId), userId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, 'USD')", productId);
        jdbc.update("INSERT INTO account_product_customer_types(product_id, customer_type) VALUES (?, 'INDIVIDUAL')", productId);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", productId);
        jdbc.update("INSERT INTO workflow_requests(request_id, policy_id, policy_code, request_type, resource_type, resource_id, "
                + "owner_user_id, created_by_user_id, reason_code, status, current_step, expires_at, decision_by_user_id, decision_at) "
                + "VALUES (?, ?, ?, 'ACCOUNT_OPEN', 'CUSTOMER_PROFILE', ?, ?, ?, 'FIXTURE', 'APPROVED', 1, CURRENT_TIMESTAMP + INTERVAL '1 hour', ?, CURRENT_TIMESTAMP)",
                workflowRequestId, workflowPolicyId, "TD_FIXTURE_" + compactId(workflowPolicyId), profileId, userId, userId, userId);
        jdbc.update("INSERT INTO customer_accounts(account_id, account_number, customer_profile_id, account_type, base_currency, "
                + "ledger_control_account_id, status, open_workflow_request_id, last_workflow_request_id, created_by_user_id) "
                + "VALUES (?, ?, ?, 'INDIVIDUAL', 'USD', ?, 'PENDING_ACTIVATION', ?, ?, ?)",
                customerAccountId, "AC" + numericId(customerAccountId), profileId, ledgerAccountId,
                workflowRequestId, workflowRequestId, userId);
        jdbc.update("INSERT INTO customer_account_product_snapshots(snapshot_id, account_id, product_id, product_code, product_type, "
                + "name_en, name_ar, currency_code, customer_type, captured_by_user_id) VALUES (?, ?, ?, ?, 'CURRENT_ACCOUNT', "
                + "'Fixture current account', 'حساب اختبار', 'USD', 'INDIVIDUAL', ?)",
                UUID.randomUUID(), customerAccountId, productId, "TD_PROD_" + compactId(productId), userId);
        jdbc.update("UPDATE customer_accounts SET product_id = ? WHERE account_id = ?", productId, customerAccountId);
        jdbc.update("INSERT INTO workflow_requests(request_id, policy_id, policy_code, request_type, resource_type, resource_id, "
                + "owner_user_id, created_by_user_id, reason_code, status, current_step, expires_at, decision_by_user_id, decision_at) "
                + "VALUES (?, ?, ?, 'ACCOUNT_ACTIVATE', 'CUSTOMER_ACCOUNT', ?, ?, ?, 'FIXTURE', 'APPROVED', 1, CURRENT_TIMESTAMP + INTERVAL '1 hour', ?, CURRENT_TIMESTAMP)",
                activationWorkflowId, workflowPolicyId, "TD_FIXTURE_" + compactId(workflowPolicyId), customerAccountId, userId, userId, userId);
        jdbc.update("INSERT INTO customer_account_workflow_actions(workflow_request_id, account_id, action_type, applied_by_user_id) "
                + "VALUES (?, ?, 'ACTIVATE', ?)", activationWorkflowId, customerAccountId, userId);
        jdbc.update("UPDATE customer_accounts SET status = 'ACTIVE', last_workflow_request_id = ? WHERE account_id = ?",
                activationWorkflowId, customerAccountId);
        jdbc.update("INSERT INTO account_product_interest_rate_versions(rate_version_id, product_id, currency_code, version_no, "
                + "rate_type, annual_rate, day_count_basis, accrual_frequency, effective_from, created_by_user_id) "
                + "VALUES (?, ?, 'USD', 1, 'FIXED', 0.05, 'ACTUAL_365', 'DAILY', CURRENT_DATE - 1, ?)",
                rateVersionId, productId, userId);
        jdbc.update("INSERT INTO term_deposits(deposit_id, customer_account_id, owner_identity_user_id, rate_version_id, principal_amount, "
                + "annual_rate, day_count_basis, currency_code, term_days, start_date, maturity_date, status, funding_state, "
                + "idempotency_key_hash, request_hash, created_by_user_id) "
                + "VALUES (?, ?, ?, ?, 1000.00, 0.05, 'ACTUAL_365', 'USD', 30, CURRENT_DATE - 31, CURRENT_DATE - 1, "
                + "'ACTIVE', 'FUNDED', ?, ?, ?)",
                depositId, customerAccountId, userId, rateVersionId, hex(depositId, "key"), hex(depositId, "request"), userId);
        return null;
        });
    }

    @AfterEach
    void deleteFixture() {
        jdbc.update("DELETE FROM term_deposits WHERE deposit_id = ?", depositId);
    }

    @Test
    void concurrentWorkersOnlyOneClaimsDueDepositAndMaturityTransitionIsIdempotent() throws Exception {
        CountDownLatch firstLocked = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = pool.submit(() -> this.<Integer>transaction(new TransactionCallback<Integer>() {
                @Override public Integer run() {
                    assertEquals(1, deposits.lockDueActive(1).size());
                    firstLocked.countDown();
                    await(releaseFirst);
                    return 1;
                }
            }));
            assertTrue(firstLocked.await(5, TimeUnit.SECONDS));

            Future<Integer> second = pool.submit(() -> transaction(() -> Integer.valueOf(deposits.lockDueActive(1).size())));
            assertEquals(0, second.get(5, TimeUnit.SECONDS));
            releaseFirst.countDown();
            assertEquals(1, first.get(5, TimeUnit.SECONDS));
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }

        assertEquals(1, deposits.markMatured(depositId));
        assertEquals(0, deposits.markMatured(depositId));
        assertEquals("MATURED", jdbc.queryForObject(
                "SELECT status FROM term_deposits WHERE deposit_id = ?", String.class, depositId));
    }

    private <T> T transaction(TransactionCallback<T> callback) {
        return new TransactionTemplate(transactionManager).execute(status -> callback.run());
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private String compactId(UUID id) { return id.toString().replace("-", "").substring(0, 12).toUpperCase(); }

    private String numericId(UUID id) {
        String digits = id.toString().replaceAll("[^0-9]", "");
        return String.format("%012d", Long.parseLong(digits.substring(0, 10)) % 1_000_000_000_000L);
    }

    private String hex(UUID id, String suffix) {
        return (id.toString().replace("-", "") + suffix + "0".repeat(32)).substring(0, 64);
    }

    @FunctionalInterface
    private interface TransactionCallback<T> { T run(); }
}
