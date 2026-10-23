package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.kyc.provider.MalwareScanVerdict;
import com.example.platform.kyc.provider.MalwareScannerProvider;
import com.example.platform.kyc.storage.EncryptedDocumentStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.mock.web.MockMultipartFile;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KycWorkflowIntegrationTests {

    private static final Set<String> OWNER_AUTHORITIES = Set.of(
            "customer:create:own", "customer:read:own", "customer:update:own",
            "kyc:case:create:own", "kyc:case:read:own", "kyc:case:submit:own",
            "kyc:document:upload:own", "kyc:document:process:own", "kyc:documents:read:own",
            "kyc:decision:approve", "privacy:data:access:confidential",
            "privacy:data:access:highly_sensitive");
    private static final Set<String> REVIEWER_AUTHORITIES = Set.of(
            "kyc:case:read:any", "kyc:documents:read:any", "kyc:document:review",
            "kyc:decision:approve", "kyc:document:request", "kyc:review:read",
            "kyc:verification:trigger", "privacy:data:access:highly_sensitive");
    private static final byte[] VALID_PDF = "%PDF-1.7\nsynthetic-test-document\n%%EOF\n"
            .getBytes(StandardCharsets.ISO_8859_1);

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private IdentityUserRepository identityUserRepository;
    @Autowired private IdentityRoleRepository identityRoleRepository;
    @Autowired private IdentityPermissionRepository identityPermissionRepository;
    @Autowired private IdentityUserDetailsService identityUserDetailsService;
    @Autowired private EncryptedDocumentStorage storage;
    @Value("${kyc.storage.root-directory}") private String storageRoot;

    @MockBean private MalwareScannerProvider malwareScanner;

    private UUID ownerId;
    private Authentication owner;
    private UUID customerProfileId;
    private UUID caseId;

    @BeforeEach
    void prepare() throws Exception {
        clearKycTables();
        clearUnreferencedCustomerProfiles();
        SecurityContextHolder.clearContext();
        ownerId = actor(OWNER_AUTHORITIES);
        owner = authenticationFor(ownerId);
        customerProfileId = createIndividualCustomerProfile(owner);
        caseId = createKycCase(owner, customerProfileId);
        given(malwareScanner.scan(any(byte[].class))).willReturn(MalwareScanVerdict.CLEAN);
    }

    @AfterEach
    void clean() {
        clearKycTables();
        clearUnreferencedCustomerProfiles();
        SecurityContextHolder.clearContext();
    }

    @Test
    void storesEncryptedFileAndRequiresScanHumanReviewAndSecondApprover() throws Exception {
        UUID documentId = upload(caseId, "EGYPTIAN_NATIONAL_ID_FRONT", "national-id-front.pdf", VALID_PDF, owner);
        assertEquals("UPLOADED", documentStatus(documentId));

        given(malwareScanner.scan(any(byte[].class))).willReturn(MalwareScanVerdict.UNAVAILABLE);
        mockMvc.perform(post("/api/kyc/documents/{id}/process", documentId)
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_extraction_results WHERE document_id = ?", Integer.class, documentId));

        given(malwareScanner.scan(any(byte[].class))).willReturn(MalwareScanVerdict.CLEAN);
        mockMvc.perform(post("/api/kyc/documents/{id}/process", documentId)
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"));
        assertEquals("UNAVAILABLE", jdbcTemplate.queryForObject(
                "SELECT result_status FROM kyc_document_extraction_results WHERE document_id = ?",
                String.class, documentId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_extraction_results WHERE document_id = ? AND encrypted_fields IS NOT NULL",
                Integer.class, documentId));

        mockMvc.perform(post("/api/kyc/cases/{id}/submit", caseId)
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        byte[] storedCiphertext = Files.readAllBytes(Path.of(storageRoot).resolve(storageKey(documentId)));
        assertNotEquals(new String(VALID_PDF, StandardCharsets.ISO_8859_1),
                new String(storedCiphertext, StandardCharsets.ISO_8859_1));
        assertTrue(storageKey(documentId).matches("[0-9a-fA-F-]{36}\\.bin"));
        assertFalse(storageKey(documentId).contains("national-id-front"));

        mockMvc.perform(get("/api/kyc/cases/{caseId}/documents/{documentId}/content", caseId, documentId)
                        .with(authentication(owner)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().bytes(VALID_PDF));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE related_subject_id = ? "
                        + "AND event_type = 'KYC.DOCUMENT_READ'",
                Integer.class, documentId));

        UUID otherOwnerId = actor(OWNER_AUTHORITIES);
        Authentication otherOwner = authenticationFor(otherOwnerId);
        mockMvc.perform(get("/api/kyc/cases/{id}", caseId).with(authentication(otherOwner)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/kyc/cases/{caseId}/documents/{documentId}/content", UUID.randomUUID(), documentId)
                        .with(authentication(owner)))
                .andExpect(status().isNotFound());

        UUID reviewerId = actor(REVIEWER_AUTHORITIES);
        Authentication reviewer = authenticationFor(reviewerId);
        mockMvc.perform(get("/api/kyc/reviews/pending").with(authentication(reviewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].caseId").value(caseId.toString()));
        mockMvc.perform(post("/api/kyc/documents/{id}/review-recommendations", documentId)
                        .with(authentication(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"VERIFIED\",\"reason\":\"OTHER\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/kyc/documents/{id}/identity-verification", documentId)
                        .with(authentication(reviewer)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.source").value("NO_OFFICIAL_PROVIDER"));

        MvcResult recommended = mockMvc.perform(post("/api/kyc/documents/{id}/review-recommendations", documentId)
                        .with(authentication(reviewer)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"VERIFIED\",\"reason\":\"OTHER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andReturn();
        UUID reviewId = UUID.fromString(objectMapper.readTree(recommended.getResponse().getContentAsByteArray())
                .get("id").asText());

        mockMvc.perform(post("/api/kyc/reviews/{id}/approve", reviewId)
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/kyc/reviews/{id}/approve", reviewId)
                        .with(authentication(reviewer)).with(csrf()))
                .andExpect(status().isForbidden());
        UUID approverId = actor(Set.of("kyc:decision:approve", "privacy:data:access:highly_sensitive"));
        Authentication approver = authenticationFor(approverId);
        mockMvc.perform(post("/api/kyc/reviews/{id}/approve", reviewId)
                        .with(authentication(approver)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"));
        assertEquals("VERIFIED", documentStatus(documentId));
        mockMvc.perform(get("/api/kyc/cases/{id}", caseId).with(authentication(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void rejectsSpoofedAndCorruptContentAndEnforcesPerTypeSizeBeforeStorage() throws Exception {
        MockMultipartFile spoofed = new MockMultipartFile("file", "fake.pdf", "application/pdf",
                "not a PDF".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/kyc/cases/{id}/documents", caseId).file(spoofed)
                        .param("documentTypeCode", "EGYPTIAN_NATIONAL_ID_FRONT")
                        .header("Accept-Language", "ar")
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("KYC_FILE_SIGNATURE_INVALID"))
                .andExpect(jsonPath("$.message").value("محتوى المستند لا يطابق نوع ملف مسموحاً."));

        MockMultipartFile corrupt = new MockMultipartFile("file", "broken.pdf", "application/pdf",
                "%PDF-1.7\nmissing eof".getBytes(StandardCharsets.ISO_8859_1));
        mockMvc.perform(multipart("/api/kyc/cases/{id}/documents", caseId).file(corrupt)
                        .param("documentTypeCode", "EGYPTIAN_NATIONAL_ID_FRONT")
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isBadRequest());

        byte[] oversized = new byte[10 * 1024 * 1024 + 1];
        MockMultipartFile large = new MockMultipartFile("file", "large.pdf", "application/pdf", oversized);
        mockMvc.perform(multipart("/api/kyc/cases/{id}/documents", caseId).file(large)
                        .param("documentTypeCode", "EGYPTIAN_NATIONAL_ID_FRONT")
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("KYC_FILE_TOO_LARGE"));
        assertEquals(0, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM kyc_documents d JOIN kyc_cases c ON c.id = d.case_id
                WHERE NOT EXISTS (SELECT 1 FROM customer_accounts a WHERE a.customer_profile_id = c.customer_profile_id)
                """, Integer.class));
    }

    @Test
    void additionalRequestAndNewVersionPreserveHistoricalRejectedDocument() throws Exception {
        UUID oldDocumentId = uploadAndProcess(caseId, "EGYPTIAN_NATIONAL_ID_FRONT", owner);
        submit(owner, caseId);

        UUID reviewerId = actor(REVIEWER_AUTHORITIES);
        Authentication reviewer = authenticationFor(reviewerId);
        UUID approverId = actor(Set.of("kyc:decision:approve", "privacy:data:access:highly_sensitive"));
        Authentication approver = authenticationFor(approverId);
        MvcResult recommendation = mockMvc.perform(post("/api/kyc/documents/{id}/review-recommendations", oldDocumentId)
                        .with(authentication(reviewer)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"NEEDS_RESUBMISSION\",\"reason\":\"IMAGE_UNREADABLE\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID reviewId = UUID.fromString(objectMapper.readTree(recommendation.getResponse().getContentAsByteArray())
                .get("id").asText());
        mockMvc.perform(post("/api/kyc/reviews/{id}/approve", reviewId)
                        .with(authentication(approver)).with(csrf()))
                .andExpect(status().isOk());
        assertEquals("NEEDS_RESUBMISSION", documentStatus(oldDocumentId));

        UUID newDocumentId = upload(caseId, "EGYPTIAN_NATIONAL_ID_FRONT", "resubmitted.pdf", VALID_PDF, owner);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT version FROM kyc_documents WHERE id = ?", Integer.class, newDocumentId));
        assertEquals("NEEDS_RESUBMISSION", documentStatus(oldDocumentId));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kyc_documents WHERE case_id = ? AND document_type_code = 'EGYPTIAN_NATIONAL_ID_FRONT'",
                Integer.class, caseId));
        process(newDocumentId, owner, MalwareScanVerdict.CLEAN);
        submit(owner, caseId);
    }

    @Test
    void rejectsCompanyOnlyDocumentForIndividualAndSupportsRequestedExtraDocument() throws Exception {
        MockMultipartFile companyDoc = new MockMultipartFile("file", "company.pdf", "application/pdf", VALID_PDF);
        mockMvc.perform(multipart("/api/kyc/cases/{id}/documents", caseId).file(companyDoc)
                        .param("documentTypeCode", "COMPANY_REGISTRATION")
                        .with(authentication(owner)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("KYC_DOCUMENT_TYPE_NOT_APPLICABLE"));

        UUID idDocument = uploadAndProcess(caseId, "EGYPTIAN_NATIONAL_ID_FRONT", owner);
        submit(owner, caseId);
        UUID reviewerId = actor(REVIEWER_AUTHORITIES);
        Authentication reviewer = authenticationFor(reviewerId);
        mockMvc.perform(post("/api/kyc/cases/{id}/document-requests", caseId)
                        .with(authentication(reviewer)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"documentTypeCode\":\"PROOF_OF_ADDRESS\",\"reason\":\"REQUIRED_INFORMATION_MISSING\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"));
        assertEquals("NEEDS_RESUBMISSION", caseStatus(caseId));

        UUID proof = upload(caseId, "PROOF_OF_ADDRESS", "address.pdf", VALID_PDF, owner);
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_requests WHERE case_id = ? AND request_status = 'OPEN'", Integer.class, caseId));
        process(proof, owner, MalwareScanVerdict.CLEAN);
        submit(owner, caseId);
        assertEquals("SUBMITTED", caseStatus(caseId));
        assertEquals("PENDING_REVIEW", documentStatus(proof));
        assertEquals("PENDING_REVIEW", documentStatus(idDocument));
    }

    @Test
    void supportsCompanyRegistrationDocumentsAndDoesNotProcessMalware() throws Exception {
        UUID companyOwnerId = actor(OWNER_AUTHORITIES);
        Authentication companyOwner = authenticationFor(companyOwnerId);
        UUID companyProfileId = createCompanyCustomerProfile(companyOwner);
        UUID companyCaseId = createKycCase(companyOwner, companyProfileId);
        UUID registration = upload(companyCaseId, "COMPANY_REGISTRATION", "synthetic-company.pdf",
                VALID_PDF, companyOwner);
        assertEquals("COMPANY", jdbcTemplate.queryForObject(
                "SELECT customer_type FROM customer_profiles WHERE id = ?", String.class, companyProfileId));

        given(malwareScanner.scan(any(byte[].class))).willReturn(MalwareScanVerdict.MALICIOUS);
        mockMvc.perform(post("/api/kyc/documents/{id}/process", registration)
                        .with(authentication(companyOwner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEEDS_RESUBMISSION"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_extraction_results WHERE document_id = ?", Integer.class, registration));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE related_subject_id = ? "
                        + "AND event_type = 'KYC.MALWARE_DETECTED'",
                Integer.class, registration));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name IN "
                        + "('bank_accounts','account_balances','money_transfers')", Integer.class));
    }

    private UUID createIndividualCustomerProfile(Authentication authentication) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/customers/individuals")
                        .with(authentication(authentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"givenName\":\"Synthetic\",\"familyName\":\"Applicant\"}"))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText());
    }

    private UUID createCompanyCustomerProfile(Authentication authentication) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/customers/companies")
                        .with(authentication(authentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"Synthetic Company Ltd\",\"displayName\":\"Synthetic Co\"}"))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText());
    }

    private UUID createKycCase(Authentication authentication, UUID profileId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/kyc/cases")
                        .with(authentication(authentication)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerProfileId\":\"" + profileId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText());
    }

    private UUID upload(UUID targetCaseId, String type, String filename, byte[] bytes,
            Authentication authentication) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, "application/pdf", bytes);
        MvcResult result = mockMvc.perform(multipart("/api/kyc/cases/{id}/documents", targetCaseId)
                        .file(file).param("documentTypeCode", type)
                        .with(authentication(authentication)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("UPLOADED"))
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText());
    }

    private UUID uploadAndProcess(UUID targetCaseId, String type, Authentication authentication) throws Exception {
        UUID id = upload(targetCaseId, type, "synthetic.pdf", VALID_PDF, authentication);
        process(id, authentication, MalwareScanVerdict.CLEAN);
        return id;
    }

    private void process(UUID id, Authentication authentication, MalwareScanVerdict verdict) throws Exception {
        given(malwareScanner.scan(any(byte[].class))).willReturn(verdict);
        mockMvc.perform(post("/api/kyc/documents/{id}/process", id)
                        .with(authentication(authentication)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"));
    }

    private void submit(Authentication authentication, UUID targetCaseId) throws Exception {
        mockMvc.perform(post("/api/kyc/cases/{id}/submit", targetCaseId)
                        .with(authentication(authentication)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));
    }

    private UUID actor(Set<String> authorities) {
        return IdentityAuthorizationTestSupport.installActor(identityUserRepository, identityRoleRepository,
                identityPermissionRepository, identityUserDetailsService, authorities);
    }

    private Authentication authenticationFor(UUID userId) {
        IdentityPrincipal principal = identityUserDetailsService.loadPrincipalById(userId);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private String storageKey(UUID documentId) {
        return jdbcTemplate.queryForObject("SELECT storage_key FROM kyc_documents WHERE id = ?", String.class, documentId);
    }

    private String documentStatus(UUID documentId) {
        return jdbcTemplate.queryForObject("SELECT status FROM kyc_documents WHERE id = ?", String.class, documentId);
    }

    private String caseStatus(UUID targetCaseId) {
        return jdbcTemplate.queryForObject("SELECT status FROM kyc_cases WHERE id = ?", String.class, targetCaseId);
    }

    private void clearKycTables() {
        String unreferencedCase = """
                SELECT c.id FROM kyc_cases c
                WHERE NOT EXISTS (SELECT 1 FROM customer_accounts a WHERE a.customer_profile_id = c.customer_profile_id)
                """;
        List<String> keys = jdbcTemplate.query("""
                SELECT d.storage_key FROM kyc_documents d
                WHERE d.case_id IN (%s)
                """.formatted(unreferencedCase), (rs, row) -> rs.getString(1));
        keys.forEach(storage::delete);
        jdbcTemplate.update("DELETE FROM kyc_audit_events WHERE case_id IN (" + unreferencedCase + ")");
        jdbcTemplate.update("""
                DELETE FROM kyc_document_rule_results WHERE document_id IN (
                    SELECT d.id FROM kyc_documents d WHERE d.case_id IN (%s))
                """.formatted(unreferencedCase));
        jdbcTemplate.update("""
                DELETE FROM kyc_document_extraction_results WHERE document_id IN (
                    SELECT d.id FROM kyc_documents d WHERE d.case_id IN (%s))
                """.formatted(unreferencedCase));
        jdbcTemplate.update("""
                DELETE FROM kyc_identity_verification_results WHERE case_id IN (%s)
                """.formatted(unreferencedCase));
        jdbcTemplate.update("""
                DELETE FROM kyc_document_reviews WHERE document_id IN (
                    SELECT d.id FROM kyc_documents d WHERE d.case_id IN (%s))
                """.formatted(unreferencedCase));
        jdbcTemplate.update("DELETE FROM kyc_document_requests WHERE case_id IN (" + unreferencedCase + ")");
        jdbcTemplate.update("DELETE FROM kyc_documents WHERE case_id IN (" + unreferencedCase + ")");
        jdbcTemplate.update("DELETE FROM kyc_cases WHERE id IN (" + unreferencedCase + ")");
    }

    private void clearUnreferencedCustomerProfiles() {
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
