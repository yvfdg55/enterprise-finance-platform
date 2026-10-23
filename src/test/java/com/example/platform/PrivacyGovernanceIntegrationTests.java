package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import com.example.platform.customer.application.CustomerProfileService;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityPermission;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.kyc.application.KycService;
import com.example.platform.privacy.api.LegalHoldRequest;
import com.example.platform.privacy.api.PrivacyRequestCreate;
import com.example.platform.privacy.api.RetentionPolicyProposalRequest;
import com.example.platform.privacy.application.PrivacyGovernanceService;
import com.example.platform.privacy.application.PrivacyRedactor;
import com.example.platform.privacy.application.PrivacyRequestService;
import com.example.platform.privacy.domain.DataClassification;
import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyException;
import com.example.platform.privacy.domain.PrivacyRequestStatus;
import com.example.platform.privacy.domain.PrivacyRequestType;
import com.example.platform.privacy.domain.PrivacyRetentionMode;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PrivacyGovernanceIntegrationTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private CustomerProfileService customerProfiles;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private KycService kyc;
    @Autowired private PrivacyGovernanceService governance;
    @Autowired private PrivacyRequestService requests;
    @Autowired private PrivacyRedactor redactor;

    @BeforeEach
    void cleanPrivacyFixtures() {
        cleanup();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = CASE category_code
                    WHEN 'IDENTITY_ACCOUNT' THEN 'CONFIDENTIAL'
                    WHEN 'IDENTITY_CREDENTIALS' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'IDENTITY_MFA_SECRET' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'CUSTOMER_PROFILE' THEN 'CONFIDENTIAL'
                    WHEN 'KYC_CASE' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'KYC_DOCUMENT' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'KYC_EXTRACTED_FIELDS' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'AUDIT_EVENT' THEN 'CONFIDENTIAL'
                    WHEN 'WORKFLOW_REQUEST' THEN 'CONFIDENTIAL'
                    WHEN 'CUSTOMER_ACCOUNT' THEN 'CONFIDENTIAL'
                    WHEN 'CUSTOMER_ACCOUNT_BALANCE' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'TRANSACTION_OPERATION' THEN 'CONFIDENTIAL'
                    WHEN 'SESSION_TOKEN' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'PUBLIC_REFERENCE' THEN 'PUBLIC'
                    ELSE 'INTERNAL' END,
                    active = TRUE, updated_at = CURRENT_TIMESTAMP
                """);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void cleanPrivacyFixturesAfterTest() {
        cleanup();
        jdbc.update("""
                UPDATE privacy_data_categories SET classification = CASE category_code
                    WHEN 'IDENTITY_ACCOUNT' THEN 'CONFIDENTIAL'
                    WHEN 'IDENTITY_CREDENTIALS' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'IDENTITY_MFA_SECRET' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'CUSTOMER_PROFILE' THEN 'CONFIDENTIAL'
                    WHEN 'KYC_CASE' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'KYC_DOCUMENT' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'KYC_EXTRACTED_FIELDS' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'AUDIT_EVENT' THEN 'CONFIDENTIAL'
                    WHEN 'WORKFLOW_REQUEST' THEN 'CONFIDENTIAL'
                    WHEN 'CUSTOMER_ACCOUNT' THEN 'CONFIDENTIAL'
                    WHEN 'CUSTOMER_ACCOUNT_BALANCE' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'TRANSACTION_OPERATION' THEN 'CONFIDENTIAL'
                    WHEN 'SESSION_TOKEN' THEN 'HIGHLY_SENSITIVE'
                    WHEN 'PUBLIC_REFERENCE' THEN 'PUBLIC'
                    ELSE 'INTERNAL' END,
                    active = TRUE, updated_at = CURRENT_TIMESTAMP
                """);
        SecurityContextHolder.clearContext();
    }

    @Test
    void confidentialCustomerAndHighlySensitiveKycNeedClassificationPermissionInAdditionToDomainPermission() {
        UUID ownerId = actor(Set.of("customer:create:own", "privacy:data:access:confidential",
                "kyc:case:create:own", "kyc:case:read:own", "privacy:data:access:highly_sensitive"));
        CustomerProfile profile = customerProfiles.createIndividual(ownerId, "Private", "Test");
        UUID caseId = kyc.createCase(profile.getId()).id();

        actor(Set.of("customer:read:any"));
        assertThrows(AccessDeniedException.class, () -> customerProfiles.findById(profile.getId()));

        actor(Set.of("kyc:case:read:any"));
        assertThrows(AccessDeniedException.class, () -> kyc.getCase(caseId));
    }

    @Test
    void privacyRequestSearchFiltersCategoriesAndCountsByCentralClassificationPermission() {
        UUID ownerId = actor(Set.of("customer:create:own", "privacy:data:access:confidential",
                "privacy:requests:create"));
        CustomerProfile profile = customerProfiles.createIndividual(ownerId, "List", "Test");
        requests.create(new PrivacyRequestCreate(PrivacyRequestType.ACCESS,
                "CUSTOMER_PROFILE", profile.getId(), "ACCESS_COPY"));

        actor(Set.of("privacy:requests:read:any"));
        var filtered = requests.list(null, 0, 20);
        assertEquals(0, filtered.total());
        assertTrue(filtered.requests().isEmpty());

        actor(Set.of("privacy:requests:read:any", "privacy:data:access:confidential"));
        var permitted = requests.list(null, 0, 20);
        assertEquals(1, permitted.total());
        assertEquals(1, permitted.requests().size());
    }

    @Test
    void onlyTheDataSubjectCanCreateARequestForTheirOwnResource() {
        UUID ownerId = actor(Set.of("customer:create:own", "privacy:data:access:confidential",
                "privacy:requests:create"));
        CustomerProfile profile = customerProfiles.createIndividual(ownerId, "Owner", "Name");
        actor(Set.of("privacy:requests:create", "privacy:data:access:confidential"));

        assertThrows(AccessDeniedException.class, () -> requests.create(new PrivacyRequestCreate(
                PrivacyRequestType.ACCESS, "CUSTOMER_PROFILE", profile.getId(), "ACCESS_COPY")));
        assertTrue(customerProfileRepository.existsById(profile.getId()));
    }

    @Test
    void legalHoldAndUnelapsedApprovedRetentionBlockDispositionWithoutExecutingDeletion() {
        UUID ownerId = actor(Set.of("customer:create:own", "privacy:data:access:confidential",
                "privacy:requests:create"));
        CustomerProfile profile = customerProfiles.createIndividual(ownerId, "Protected", "Customer");
        var request = requests.create(new PrivacyRequestCreate(PrivacyRequestType.ERASURE,
                "CUSTOMER_PROFILE", profile.getId(), "ACCOUNT_CLOSED"));

        UUID proposer = actor(Set.of("privacy:retention:propose", "privacy:retention:approve",
                "privacy:data:access:confidential"));
        var proposed = governance.proposeRetentionPolicy(new RetentionPolicyProposalRequest(
                "CUSTOMER_PROFILE", PrivacyRetentionMode.TIME_BOUND, 365,
                PrivacyDispositionAction.ERASURE, "COUNSEL_POLICY_TEST_01", "LEGAL_REVIEW"));
        assertEquals("PENDING_APPROVAL", proposed.status());
        assertThrows(AccessDeniedException.class,
                () -> governance.approveRetentionPolicy(proposed.policyId(), "SEPARATION_OF_DUTIES"));

        UUID approver = actor(Set.of("privacy:retention:approve", "privacy:data:access:confidential"));
        var active = governance.approveRetentionPolicy(proposed.policyId(), "SEPARATION_OF_DUTIES");
        assertEquals("ACTIVE", active.status());
        assertFalse(proposer.equals(approver));

        UUID reviewer = actor(Set.of("privacy:requests:review", "privacy:data:access:confidential"));
        var approvedRequest = requests.decide(request.requestId(), true, "REQUEST_VERIFIED");
        assertEquals(PrivacyRequestStatus.APPROVED, approvedRequest.status());

        actor(Set.of("privacy:holds:manage", "privacy:data:access:confidential"));
        var hold = governance.placeLegalHold(new LegalHoldRequest("CUSTOMER_PROFILE", "CUSTOMER_PROFILE",
                profile.getId(), ownerId, "LEGAL_MATTER_REF_2026_01", "LITIGATION_HOLD"));
        actor(Set.of("privacy:requests:review", "privacy:data:access:confidential"));
        var held = requests.checkDisposition(request.requestId());
        assertFalse(held.eligibleForControlledFulfillment());
        assertEquals("LEGAL_HOLD_ACTIVE", held.outcomeCode());
        assertFalse(held.destructiveActionExecuted());

        actor(Set.of("privacy:holds:manage", "privacy:data:access:confidential"));
        governance.releaseLegalHold(hold.holdId(), "HOLD_CLEARED_BY_COUNSEL");
        actor(Set.of("privacy:requests:review", "privacy:data:access:confidential"));
        var retained = requests.checkDisposition(request.requestId());
        assertFalse(retained.eligibleForControlledFulfillment());
        assertEquals("RETENTION_PERIOD_ACTIVE", retained.outcomeCode());
        assertFalse(retained.destructiveActionExecuted());
        assertTrue(customerProfileRepository.existsById(profile.getId()));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM audit_events "
                + "WHERE event_type = 'PRIVACY.DISPOSITION_EVALUATED' AND operation_id = ?",
                Integer.class, request.requestId()));
        assertFalse(jdbc.queryForObject("SELECT active FROM privacy_legal_holds WHERE hold_id = ?",
                Boolean.class, hold.holdId()));
    }

    @Test
    void identityWithoutPrivacyAdministrationPermissionCannotReadThePolicyCatalog() throws Exception {
        actor(Set.of("identity:read"));
        mockMvc.perform(get("/api/privacy/categories").with(user("ordinary").authorities(() -> "identity:read")))
                .andExpect(status().isForbidden());
    }

    @Test
    void classificationCanOnlyBeRaisedWithoutSeparateApprovedDowngradeWorkflow() {
        actor(Set.of("privacy:classification:manage"));
        var updated = governance.updateClassification("CUSTOMER_PROFILE", DataClassification.HIGHLY_SENSITIVE);
        assertEquals(DataClassification.HIGHLY_SENSITIVE, updated.classification());
        PrivacyException exception = assertThrows(PrivacyException.class,
                () -> governance.updateClassification("CUSTOMER_PROFILE", DataClassification.PUBLIC));
        assertEquals("PRIVACY_CLASSIFICATION_DOWNGRADE_REQUIRES_REVIEW", exception.code());
    }

    @Test
    void apiErrorRedactorRemovesNationalIdsEmailsSecretsAndDocumentLikeBlobs() {
        String value = "national=12345678901234 email=person@example.test password=hunter2 "
                + "token=abc123 content=" + "A".repeat(100);
        String safe = redactor.redact(value);
        assertFalse(safe.contains("12345678901234"));
        assertFalse(safe.contains("person@example.test"));
        assertFalse(safe.contains("hunter2"));
        assertFalse(safe.contains("abc123"));
        assertFalse(safe.contains("A".repeat(96)));
        assertTrue(safe.contains("[REDACTED_NATIONAL_ID]"));
    }

    private UUID actor(Set<String> authorities) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        var granted = authorities.stream().map(code -> permissions.findByCode(code)
                .orElseGet(() -> permissions.saveAndFlush(new IdentityPermission(code)))).toList();
        IdentityRole role = roles.saveAndFlush(new IdentityRole("PRIVACY_TEST_ROLE_" + suffix));
        granted.forEach(role::grant);
        roles.saveAndFlush(role);
        IdentityUser user = IdentityUser.pendingUser("privacy-test-" + suffix,
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(10).encode(UUID.randomUUID().toString()));
        user.changeStatus(IdentityUserStatus.ACTIVE);
        user.assignRole(role);
        user = users.saveAndFlush(user);
        setActor(user.getId());
        return user.getId();
    }

    private void setActor(UUID userId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(userId);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM privacy_data_requests");
        jdbc.update("DELETE FROM privacy_legal_holds");
        jdbc.update("DELETE FROM privacy_retention_policies WHERE version > 0");
        String unreferencedCases = """
                SELECT c.id FROM kyc_cases c
                WHERE NOT EXISTS (SELECT 1 FROM customer_accounts a WHERE a.customer_profile_id = c.customer_profile_id)
                """;
        jdbc.update("DELETE FROM kyc_audit_events WHERE case_id IN (" + unreferencedCases + ")");
        jdbc.update("DELETE FROM kyc_document_reviews WHERE document_id IN (SELECT id FROM kyc_documents WHERE case_id IN ("
                + unreferencedCases + "))");
        jdbc.update("DELETE FROM kyc_document_requests WHERE case_id IN (" + unreferencedCases + ")");
        jdbc.update("DELETE FROM kyc_document_rule_results WHERE document_id IN (SELECT id FROM kyc_documents WHERE case_id IN ("
                + unreferencedCases + "))");
        jdbc.update("DELETE FROM kyc_document_extraction_results WHERE document_id IN (SELECT id FROM kyc_documents WHERE case_id IN ("
                + unreferencedCases + "))");
        jdbc.update("DELETE FROM kyc_identity_verification_results WHERE case_id IN (" + unreferencedCases + ")");
        jdbc.update("DELETE FROM kyc_documents WHERE case_id IN (" + unreferencedCases + ")");
        jdbc.update("DELETE FROM kyc_cases WHERE id IN (" + unreferencedCases + ")");
        jdbc.update("""
                DELETE FROM individual_customer_details WHERE customer_profile_id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
        jdbc.update("""
                DELETE FROM company_customer_details WHERE customer_profile_id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
        jdbc.update("""
                DELETE FROM customer_profiles WHERE id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
    }
}
