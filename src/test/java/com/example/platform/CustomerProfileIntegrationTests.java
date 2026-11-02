package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerProfileIntegrationTests {

    private static final Set<String> CUSTOMER_OWNER_AUTHORITIES = Set.of(
            "customer:create:own", "customer:read:own", "customer:update:own",
            "privacy:data:access:confidential");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private IdentityUserRepository identityUserRepository;
    @Autowired private IdentityRoleRepository identityRoleRepository;
    @Autowired private IdentityPermissionRepository identityPermissionRepository;
    @Autowired private IdentityUserDetailsService identityUserDetailsService;
    @Autowired private PrivacyAuthorizationPolicy privacyAuthorizationPolicy;

    private UUID ownerId;
    private Authentication ownerAuthentication;

    @BeforeEach
    void prepareCustomerTablesAndAuthorizedOwner() {
        clearCustomerTables();
        SecurityContextHolder.clearContext();
        ownerId = IdentityAuthorizationTestSupport.installActor(
                identityUserRepository,
                identityRoleRepository,
                identityPermissionRepository,
                identityUserDetailsService,
                CUSTOMER_OWNER_AUTHORITIES);
        ownerAuthentication = authenticationFor(ownerId);
        assertTrue(privacyAuthorizationPolicy.mayAccess(ownerAuthentication, "CUSTOMER_PROFILE"));
    }

    @AfterEach
    void cleanCustomerTablesAndSecurityContext() {
        clearCustomerTables();
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsReadsAndUpdatesAnIndividualProfileLinkedToTheLoginAccount() throws Exception {
        long identityUsersBefore = identityUserRepository.count();
        MvcResult created = mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"سلمى\",\"familyName\":\"اختبار\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.identityUserId").value(ownerId.toString()))
                .andExpect(jsonPath("$.type").value("INDIVIDUAL"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.individual.givenName").value("سلمى"))
                .andReturn();
        JsonNode response = objectMapper.readTree(created.getResponse().getContentAsByteArray());
        UUID profileId = UUID.fromString(response.get("id").asText());

        mockMvc.perform(get("/api/customers/{id}", profileId).with(authentication(ownerAuthentication)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.individual.familyName").value("اختبار"));

        mockMvc.perform(put("/api/customers/{id}/individual", profileId)
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"ليلى\",\"familyName\":\"تجربة\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.individual.givenName").value("ليلى"))
                .andExpect(jsonPath("$.individual.familyName").value("تجربة"));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM customer_profiles WHERE id = ? AND identity_user_id = ? AND customer_type = 'INDIVIDUAL'",
                Integer.class, profileId, ownerId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM individual_customer_details WHERE customer_profile_id = ? AND given_name = ?",
                Integer.class, profileId, "ليلى"));
        assertEquals(identityUsersBefore, identityUserRepository.count(),
                "Creating a customer profile must not create or merge identity credentials");
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("DELETE FROM identity_users WHERE id = ?", ownerId),
                "A linked identity account must not be deleted through the normal database path");
    }

    @Test
    void createsCompanyInItsOwnDetailsTableWithoutCollectingRegistrationIdentifiers() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/customers/companies")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"شركة اختبار اصطناعية\",\"displayName\":\"اختبار\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("COMPANY"))
                .andExpect(jsonPath("$.company.legalName").value("شركة اختبار اصطناعية"))
                .andReturn();
        UUID profileId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsByteArray())
                .get("id").asText());

        mockMvc.perform(put("/api/customers/{id}/company", profileId)
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"شركة محدثة اصطناعية\",\"displayName\":\"اسم محدث\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.company.legalName").value("شركة محدثة اصطناعية"));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_customer_details WHERE customer_profile_id = ? AND legal_name = ?",
                Integer.class, profileId, "شركة محدثة اصطناعية"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM individual_customer_details WHERE customer_profile_id = ?",
                Integer.class, profileId));
    }

    @Test
    void ownerCannotReadOrUpdateAnotherCustomersProfile() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"Synthetic\",\"familyName\":\"Customer\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID profileId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsByteArray())
                .get("id").asText());

        UUID anotherUserId = IdentityAuthorizationTestSupport.installActor(
                identityUserRepository, identityRoleRepository, identityPermissionRepository,
                identityUserDetailsService, Set.of("customer:read:own", "customer:update:own",
                        "privacy:data:access:confidential"));
        Authentication anotherUser = authenticationFor(anotherUserId);

        mockMvc.perform(get("/api/customers/{id}", profileId).with(authentication(anotherUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(put("/api/customers/{id}/individual", profileId)
                        .with(authentication(anotherUser)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"Intruder\",\"familyName\":\"Attempt\"}"))
                .andExpect(status().isForbidden());

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM individual_customer_details WHERE customer_profile_id = ? AND given_name = ?",
                Integer.class, profileId, "Synthetic"));
    }

    @Test
    void authenticatedEmployeeWithoutCustomerPermissionIsDenied() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"Private\",\"familyName\":\"Record\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID profileId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsByteArray())
                .get("id").asText());

        mockMvc.perform(get("/api/customers/{id}", profileId)
                        .with(user("employee").authorities(new SimpleGrantedAuthority("identity:read"))))
                .andExpect(status().isForbidden());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM customer_profiles WHERE id = ?", Integer.class, profileId));
    }

    @Test
    void validationDuplicateLinksAndWrongSubtypeAreRejectedWithoutCreatingFinancialRecords() throws Exception {
        mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"  \",\"familyName\":\"Test\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        MvcResult created = mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"Test\",\"familyName\":\"Person\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID profileId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsByteArray())
                .get("id").asText());

        mockMvc.perform(post("/api/customers/companies")
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"Duplicate synthetic company\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_PROFILE_EXISTS"))
                .andExpect(jsonPath("$.message").value("يوجد ملف عميل مرتبط بهذا الحساب بالفعل."));

        mockMvc.perform(put("/api/customers/{id}/company", profileId)
                        .with(authentication(ownerAuthentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"Not a company\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_PROFILE_TYPE_MISMATCH"));

        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM customer_profiles p
                WHERE NOT EXISTS (SELECT 1 FROM customer_accounts a WHERE a.customer_profile_id = p.id)
                """, Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM customer_profiles WHERE id = ? AND profile_status <> 'DRAFT'",
                Integer.class, profileId));
        assertNull(jdbcTemplate.queryForObject("SELECT to_regclass('public.bank_accounts')", String.class));
        assertNotNull(jdbcTemplate.queryForObject("SELECT to_regclass('public.customer_accounts')", String.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customer_accounts WHERE customer_profile_id = ?",
                Integer.class, profileId));
        assertEquals(0, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'identity_users'
                  AND column_name IN ('given_name', 'family_name', 'legal_name')
                """, Integer.class));
    }

    private Authentication authenticationFor(UUID identityUserId) {
        IdentityPrincipal principal = identityUserDetailsService.loadPrincipalById(identityUserId);
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities());
    }

    private void clearCustomerTables() {
        jdbcTemplate.update("""
                DELETE FROM individual_customer_details WHERE customer_profile_id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
        jdbcTemplate.update("""
                DELETE FROM company_customer_details WHERE customer_profile_id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
        jdbcTemplate.update("""
                DELETE FROM customer_profiles WHERE id NOT IN (
                    SELECT customer_profile_id FROM customer_accounts)
                """);
    }
}
