package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.api.OpenCustomerAccountRequest;
import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.branch.application.BankBranchService;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.kyc.application.KycAccountEligibilityQuery;
import com.example.platform.ledger.application.CreateLedgerAccount;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerAccountService;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerAccountIntegrationTests {

    private static final String CURRENCY = "EGP";
    private static final String CONTROL_ACCOUNT_CODE = "TEST_ACCOUNTS_CUSTOMER_CONTROL";
    private static final String OFFSET_ACCOUNT_CODE = "TEST_ACCOUNTS_FUNDING_OFFSET";
    private static final Set<String> PLATFORM_AUTHORITIES = Set.of(
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive",
            "ledger:currency:policy:manage", "ledger:accounts:manage", "ledger:accounts:read",
            "ledger:entries:create", "ledger:entries:post", "ledger:entries:reverse",
            "accounts:ledger-mappings:manage", "accounts:approve", "branches:create", "branches:read",
            "branches:activate");
    private static final Set<String> OWNER_AUTHORITIES = Set.of(
            "workflow:requests:create", "accounts:open", "accounts:activate", "accounts:close", "accounts:branch:change",
            "accounts:read:own", "accounts:balance:read:own",
            "customer:create:own", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive");
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            "accounts:approve", "accounts:activate", "accounts:close",
            "privacy:data:access:confidential", "privacy:data:access:highly_sensitive");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileRepository profiles;
    @Autowired private CustomerAccountService accounts;
    @Autowired private BankBranchService branches;
    @Autowired private CustomerAccountLedgerMappingService mappings;
    @Autowired private WorkflowService workflows;
    @Autowired private LedgerCurrencyPolicyService currencies;
    @Autowired private LedgerAccountService ledgerAccounts;
    @Autowired private LedgerJournalService journals;

    private UUID platformActorId;
    private UUID controlAccountId;
    private UUID offsetAccountId;
    private UUID defaultProductId;

    @BeforeEach
    void prepareLedgerControlConfiguration() {
        SecurityContextHolder.clearContext();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'CONFIDENTIAL', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT'
                """);
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = 'HIGHLY_SENSITIVE', active = TRUE,
                    updated_at = CURRENT_TIMESTAMP WHERE category_code = 'CUSTOMER_ACCOUNT_BALANCE'
                """);
        platformActorId = actor(PLATFORM_AUTHORITIES);
        setActor(platformActorId);
        currencies.configure(CURRENCY, 2, RoundingMode.HALF_UP);
        defaultProductId = createActiveProduct(platformActorId, "TEST_DEFAULT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        controlAccountId = findOrCreateLedgerAccount(CONTROL_ACCOUNT_CODE, LedgerAccountType.LIABILITY,
                "Synthetic customer deposit control", "حساب تحكم لودائع العملاء الاصطناعية");
        offsetAccountId = findOrCreateLedgerAccount(OFFSET_ACCOUNT_CODE, LedgerAccountType.ASSET,
                "Synthetic funding offset", "حساب مقابل للتمويل الاصطناعي");
        Integer mappingCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_mappings
                WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                """, Integer.class, CURRENCY);
        if (mappingCount == null || mappingCount == 0) {
            mappings.configure(CustomerType.INDIVIDUAL, CURRENCY, controlAccountId);
        } else {
            controlAccountId = jdbc.queryForObject("""
                    SELECT ledger_control_account_id FROM customer_account_ledger_mappings
                    WHERE account_type = 'INDIVIDUAL' AND currency_code = ?
                    """, UUID.class, CURRENCY);
        }
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void openingRequiresApprovedWorkflowAndReturnsBilingualValidationMessages() throws Exception {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        Authentication owner = authenticationFor(ownerId);
        OpenCustomerAccountRequest command = new OpenCustomerAccountRequest(
                profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");

        mockMvc.perform(post("/api/accounts").with(authentication(owner)).with(csrf())
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON).content(new com.fasterxml.jackson.databind.ObjectMapper()
                                .writeValueAsString(command)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ACCOUNT_APPROVAL_REQUIRED"))
                .andExpect(jsonPath("$.message").value("يلزم وجود طلب سير عمل معتمد ومطابق."));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM customer_accounts WHERE customer_profile_id = ?",
                Integer.class, profileId));

        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        mockMvc.perform(post("/api/accounts").with(authentication(owner)).with(csrf())
                        .header("Accept-Language", "en")
                        .contentType(MediaType.APPLICATION_JSON).content(new com.fasterxml.jackson.databind.ObjectMapper()
                                .writeValueAsString(command)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.account.status").value("PENDING_ACTIVATION"))
                .andExpect(jsonPath("$.account.accountNumber").value(org.hamcrest.Matchers.matchesPattern("AC[0-9]{12}")));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM customer_accounts WHERE customer_profile_id = ?",
                Integer.class, profileId));
    }

    @Test
    void openingAssignsTheSelectedActiveCurrencyCompatibleProduct() {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(platformActorId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");

        assertEquals(defaultProductId, account.productId());
        assertEquals(defaultProductId, jdbc.queryForObject("SELECT product_id FROM customer_accounts WHERE account_id = ?",
                UUID.class, account.accountId()));
    }

    @Test
    void preservesOpeningBranchSeparatelyFromCurrentBranchWithoutFinancialChanges() {
        UUID openingBranchId = createActiveBranch("OPENING");
        UUID currentBranchId = createActiveBranch("CURRENT");
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(platformActorId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);

        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN",
                openingBranchId);
        assertEquals(openingBranchId, account.openingBranchId());
        assertEquals(openingBranchId, account.currentBranchId());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM customer_account_ledger_movements WHERE account_id = ?",
                Integer.class, account.accountId()));

        var moved = accounts.changeCurrentBranch(account.accountId(), currentBranchId, "BRANCH_TRANSFER");
        assertEquals(openingBranchId, moved.openingBranchId());
        assertEquals(currentBranchId, moved.currentBranchId());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM customer_account_ledger_movements WHERE account_id = ?",
                Integer.class, account.accountId()));
    }

    @Test
    void activationRequiresVerifiedKycAndPostedGlMovementsReconcileAndCloseOnlyAtZero() {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");

        UUID activationRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequestId, "ACTIVATE_APPROVED");
        setActor(approverId);
        CustomerAccountException noKyc = assertThrows(CustomerAccountException.class,
                () -> accounts.activate(account.accountId(), activationRequestId, "KYC_REQUIRED"));
        assertEquals("CUSTOMER_ACCOUNT_KYC_NOT_APPROVED", noKyc.code());
        assertEquals("PENDING_ACTIVATION", jdbc.queryForObject(
                "SELECT status FROM customer_accounts WHERE account_id = ?", String.class, account.accountId()));

        UUID posterId = platformActorId;
        String failedPostKey = "pending-account-post-" + UUID.randomUUID();
        setActor(posterId);
        assertThrows(CustomerAccountException.class, () -> postFunding(account.accountId(), failedPostKey));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_entries
                WHERE source_code = 'CUSTOMER_ACCOUNT' AND source_id = ?
                """, Integer.class, account.accountId()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements WHERE account_id = ?
                """, Integer.class, account.accountId()));

        insertVerifiedKycCase(profileId, ownerId);
        setActor(approverId);
        assertEquals("ACTIVE", accounts.activate(account.accountId(), activationRequestId, "KYC_VERIFIED").status().name());

        setActor(posterId);
        var posted = postFunding(account.accountId(), "account-funding-" + UUID.randomUUID());
        assertEquals("POSTED", posted.status().name());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements WHERE account_id = ? AND ledger_entry_id = ?
                """, Integer.class, account.accountId(), posted.entryId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM customer_account_ledger_movements m
                JOIN ledger_journal_entries e ON e.entry_id = m.ledger_entry_id
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                    AND l.account_id = (SELECT ledger_control_account_id FROM customer_accounts
                                        WHERE account_id = m.account_id)
                WHERE m.account_id = ? AND m.ledger_entry_id = ?
                  AND e.status = 'POSTED' AND e.source_code = 'CUSTOMER_ACCOUNT'
                  AND e.source_id = m.account_id AND e.currency_code = m.currency_code
                  AND m.currency_code = l.currency_code AND m.side = l.side AND m.amount = l.amount
                """, Integer.class, account.accountId(), posted.entryId()));
        assertEquals(new BigDecimal("25.00"), readBalanceAsOwner(account.accountId(), ownerId));

        UUID firstCloseRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_CLOSE",
                account.accountId(), "ACCOUNT_CLOSE");
        setActor(approverId);
        workflows.approve(firstCloseRequest, "CLOSE_APPROVED");
        setActor(ownerId);
        CustomerAccountException nonzeroClose = assertThrows(CustomerAccountException.class,
                () -> accounts.close(account.accountId(), firstCloseRequest, "CLOSE_NONZERO"));
        assertEquals("CUSTOMER_ACCOUNT_NONZERO_BALANCE", nonzeroClose.code());
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM customer_accounts WHERE account_id = ?", String.class, account.accountId()));

        setActor(posterId);
        journals.reversePostedEntry(posted.entryId(), "ACCOUNT_FUNDING_REVERSAL",
                "account-reversal-" + UUID.randomUUID());
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_account_ledger_movements WHERE account_id = ?
                """, Integer.class, account.accountId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM customer_account_ledger_movements reversal
                JOIN customer_account_ledger_movements original
                  ON original.movement_id = reversal.reversal_of_movement_id
                JOIN ledger_journal_entries e ON e.entry_id = reversal.ledger_entry_id
                JOIN ledger_journal_lines l ON l.entry_id = e.entry_id
                    AND l.account_id = (SELECT ledger_control_account_id FROM customer_accounts
                                        WHERE account_id = reversal.account_id)
                WHERE reversal.account_id = ? AND original.ledger_entry_id = ?
                  AND e.status = 'POSTED' AND e.source_code = 'LEDGER_REVERSAL'
                  AND e.reversal_of_entry_id = original.ledger_entry_id
                  AND e.source_id = original.ledger_entry_id
                  AND reversal.currency_code = original.currency_code
                  AND reversal.currency_code = l.currency_code
                  AND reversal.amount = original.amount AND reversal.amount = l.amount
                  AND reversal.side <> original.side
                """, Integer.class, account.accountId(), posted.entryId()));
        assertEquals(BigDecimal.ZERO.setScale(2), readBalanceAsOwner(account.accountId(), ownerId));

        UUID finalCloseRequest = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_CLOSE",
                account.accountId(), "ACCOUNT_CLOSE");
        setActor(approverId);
        workflows.approve(finalCloseRequest, "ZERO_BALANCE_CLOSE_APPROVED");
        setActor(ownerId);
        assertEquals("CLOSED", accounts.close(account.accountId(), finalCloseRequest, "CLOSE_ZERO").status().name());

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                UPDATE customer_account_ledger_movements SET amount = 999.99 WHERE account_id = ?
                """, account.accountId()));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                DELETE FROM customer_account_ledger_movements WHERE account_id = ?
                """, account.accountId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'ACCOUNT.LEDGER_MOVEMENT_LINKED'
                  AND subject_id = ? AND actor_user_id = ?
                """, Integer.class, account.accountId(), posterId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'ACCOUNT.LEDGER_REVERSAL_LINKED'
                  AND subject_id = ? AND actor_user_id = ?
                """, Integer.class, account.accountId(), posterId));
    }

    @Test
    void accountAndBalanceEndpointsRejectAnAuthenticatedUserWithoutAccountPermissions() throws Exception {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");

        UUID unauthorizedId = actor(Set.of("identity:read", "privacy:data:access:confidential"));
        Authentication unauthorized = authenticationFor(unauthorizedId);
        mockMvc.perform(get("/api/accounts/{id}", account.accountId()).with(authentication(unauthorized)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/accounts/{id}/balance", account.accountId()).with(authentication(unauthorized)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/accounts/{id}/balance", account.accountId()).with(user("ordinary-user")))
                .andExpect(status().isForbidden());
    }

    @Test
    void accountTransactionsEndpointReturnsOrderedPagedPostedMovementsAndProtectsOwnership() throws Exception {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");
        UUID activationRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequestId, "ACTIVATE_APPROVED");
        insertVerifiedKycCase(profileId, ownerId);
        setActor(approverId);
        accounts.activate(account.accountId(), activationRequestId, "KYC_VERIFIED");
        setActor(platformActorId);
        var posted = postFunding(account.accountId(), "statement-funding-" + UUID.randomUUID());
        journals.reversePostedEntry(posted.entryId(), "STATEMENT_REVERSAL", "statement-reversal-" + UUID.randomUUID());

        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("page", "0").param("size", "1")
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.entries.length()").value(1))
                .andExpect(jsonPath("$.entries[0].side").value("DEBIT"));

        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("page", "1").param("size", "1")
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.entries.length()").value(1))
                .andExpect(jsonPath("$.entries[0].side").value("CREDIT"));

        UUID otherUser = actor(Set.of("accounts:read:own", "privacy:data:access:confidential"));
        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .with(authentication(authenticationFor(otherUser))))
                .andExpect(status().isForbidden());
    }

    @Test
    void accountTransactionsEndpointFiltersInclusiveDatesAndCalculatesBalancesAcrossAllPages() throws Exception {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");
        UUID activationRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequestId, "ACTIVATE_APPROVED");
        insertVerifiedKycCase(profileId, ownerId);
        setActor(approverId);
        accounts.activate(account.accountId(), activationRequestId, "KYC_VERIFIED");

        setActor(platformActorId);
        var firstFunding = postFunding(account.accountId(), "statement-period-first-" + UUID.randomUUID());
        journals.reversePostedEntry(firstFunding.entryId(), "STATEMENT_PERIOD_REVERSAL",
                "statement-period-reversal-" + UUID.randomUUID());
        postFunding(account.accountId(), "statement-period-second-" + UUID.randomUUID());

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("fromDate", today.toString()).param("toDate", today.toString())
                        .param("page", "0").param("size", "1")
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fromDate").value(today.toString()))
                .andExpect(jsonPath("$.toDate").value(today.toString()))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.openingBalance").value(0))
                .andExpect(jsonPath("$.closingBalance").value(25))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.entries.length()").value(1));

        LocalDate tomorrow = today.plusDays(1);
        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("fromDate", tomorrow.toString()).param("toDate", tomorrow.toString())
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.openingBalance").value(25))
                .andExpect(jsonPath("$.closingBalance").value(25))
                .andExpect(jsonPath("$.entries.length()").value(0));

        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("fromDate", tomorrow.toString()).param("toDate", today.toString())
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ACCOUNT_STATEMENT_PERIOD_INVALID"));
    }

    @Test
    void accountTransactionsEndpointFiltersReversedCreditsAndRejectsUnknownFilterValues() throws Exception {
        UUID ownerId = actor(OWNER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID profileId = createIndividualProfile(ownerId);
        UUID openRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_OPEN", profileId, "ACCOUNT_OPEN");
        setActor(approverId);
        workflows.approve(openRequestId, "OPEN_APPROVED");
        setActor(ownerId);
        var account = accounts.open(profileId, defaultProductId, CURRENCY, openRequestId, "ACCOUNT_OPEN");
        UUID activationRequestId = createWorkflow(ownerId, "CUSTOMER_ACCOUNT_ACTIVATE",
                account.accountId(), "ACCOUNT_ACTIVATE");
        setActor(approverId);
        workflows.approve(activationRequestId, "ACTIVATE_APPROVED");
        insertVerifiedKycCase(profileId, ownerId);
        setActor(approverId);
        accounts.activate(account.accountId(), activationRequestId, "KYC_VERIFIED");
        setActor(platformActorId);
        var posted = postFunding(account.accountId(), "statement-filter-posted-" + UUID.randomUUID());
        journals.reversePostedEntry(posted.entryId(), "STATEMENT_FILTER_REVERSAL",
                "statement-filter-reversal-" + UUID.randomUUID());

        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("status", "REVERSED").param("side", "CREDIT")
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.entries[0].status").value("REVERSED"))
                .andExpect(jsonPath("$.entries[0].side").value("CREDIT"));

        mockMvc.perform(get("/api/accounts/{id}/transactions", account.accountId())
                        .param("status", "SETTLED")
                        .with(authentication(authenticationFor(ownerId))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ACCOUNT_REQUEST_INVALID"));
    }

    private UUID createIndividualProfile(UUID ownerId) {
        IdentityUser owner = users.findById(ownerId).orElseThrow();
        return profiles.saveAndFlush(CustomerProfile.individual(owner, "Synthetic", "Account Holder")).getId();
    }

    private UUID createWorkflow(UUID ownerId, String policyCode, UUID resourceId, String reasonCode) {
        setActor(ownerId);
        return workflows.create(new CreateWorkflowRequest(policyCode, resourceId, null, reasonCode, 60)).requestId();
    }

    private void insertVerifiedKycCase(UUID profileId, UUID ownerId) {
        UUID caseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kyc_cases(id, customer_profile_id, applicant_user_id, status)
                VALUES (?, ?, ?, 'APPROVED')
                """, caseId, profileId, ownerId);
        jdbc.update("""
                INSERT INTO kyc_documents(id, case_id, document_type_code, version, storage_key,
                    detected_mime_type, file_size_bytes, sha256_hex, status, uploaded_by_user_id)
                VALUES (?, ?, 'PASSPORT', 1, ?, 'application/pdf', 32, ?, 'VERIFIED', ?)
                """, documentId, caseId, documentId + ".bin", "a".repeat(64), ownerId);
    }

    private com.example.platform.ledger.domain.LedgerEntryRecord postFunding(UUID customerAccountId, String key) {
        return journals.createAndPost(new JournalDraft(CURRENCY, "CUSTOMER_ACCOUNT", customerAccountId,
                "ACCOUNT_FUNDING", List.of(
                        new JournalLineDraft(offsetAccountId, LedgerLineSide.DEBIT,
                                new BigDecimal("25.00"), "ACCOUNT_FUNDING"),
                        new JournalLineDraft(controlAccountId, LedgerLineSide.CREDIT,
                                new BigDecimal("25.00"), "ACCOUNT_FUNDING"))), key);
    }

    private BigDecimal readBalanceAsOwner(UUID accountId, UUID ownerId) {
        setActor(ownerId);
        return accounts.readBalance(accountId).amount();
    }

    private UUID findOrCreateLedgerAccount(String code, LedgerAccountType type, String nameEn, String nameAr) {
        List<UUID> matches = jdbc.query("SELECT account_id FROM ledger_accounts WHERE account_code = ?",
                (rs, row) -> rs.getObject(1, UUID.class), code);
        if (!matches.isEmpty()) {
            return matches.getFirst();
        }
        return ledgerAccounts.create(new CreateLedgerAccount(code, type, null, nameEn, nameAr)).accountId();
    }

    private UUID createActiveProduct(UUID actorId, String code) {
        UUID productId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_products(
                    product_id, product_code, product_type, name_en, name_ar, status,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, 'CURRENT_ACCOUNT', 'Test product', 'منتج اختبار', 'DRAFT', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, productId, code, actorId);
        jdbc.update("INSERT INTO account_product_currencies(product_id, currency_code) VALUES (?, ?)",
                productId, CURRENCY);
        jdbc.update("UPDATE account_products SET status = 'ACTIVE' WHERE product_id = ?", productId);
        return productId;
    }

    private UUID createActiveBranch(String suffix) {
        setActor(platformActorId);
        String code = "TEST_" + suffix + "_" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 12).toUpperCase();
        var branch = branches.create(code, "Test Branch", "فرع اختبار", "Cairo", "القاهرة");
        return branches.activate(branch.branchId()).branchId();
    }

    private UUID actor(Set<String> authorities) {
        return IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails, authorities);
    }

    private void setActor(UUID userId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(userId);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    }

    private Authentication authenticationFor(UUID userId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(userId);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }
}
