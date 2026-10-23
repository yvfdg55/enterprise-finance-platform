package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;
import java.time.Instant;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditEventIntegrationTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuditEventService auditEvents;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private IdentityUserRepository userRepository;
    @Autowired private IdentityRoleRepository roleRepository;
    @Autowired private IdentityPermissionRepository permissionRepository;
    @Autowired private IdentityUserDetailsService userDetailsService;

    private UUID actorId;
    private Authentication auditor;

    @BeforeEach
    void createAuditor() {
        jdbcTemplate.update("DELETE FROM SPRING_SESSION");
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        IdentityAuthorizationTestSupport.cleanUnreferencedIdentityFixtures(jdbcTemplate);
        actorId = IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService,
                Set.of("audit:events:read", "privacy:data:access:confidential"));
        IdentityPrincipal principal = userDetailsService.loadPrincipalById(actorId);
        auditor = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    @AfterEach
    void clearThreadContext() {
        MDC.remove("traceId");
        SecurityContextHolder.clearContext();
    }

    @Test
    void addsARequestTraceIdToTheResponseForCrossLogCorrelation() throws Exception {
        String traceId = mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Trace-Id"))
                .andReturn().getResponse().getHeader("X-Trace-Id");

        UUID.fromString(traceId);
    }

    @Test
    void recordsAndSearchesByEventActorTimeAndCorrelationWithoutSensitivePayload() throws Exception {
        String correlationId = "audit-test-" + UUID.randomUUID();
        MDC.put("traceId", correlationId);
        UUID eventId = auditEvents.recordStandalone(AuditEventDraft.user(actorId,
                "TEST.AUDIT.POLICY_CHANGED", "IDENTITY", UUID.randomUUID(),
                "IDENTITY_ROLE", UUID.randomUUID(), null, "LIMITED", "RESTRICTED",
                AuditOutcome.SUCCESS, "POLICY_UPDATE", "POLICY_CHANGED"));
        Instant now = Instant.now();

        String response = mockMvc.perform(get("/api/audit/events")
                        .with(authentication(auditor))
                        .param("eventType", "TEST.AUDIT.POLICY_CHANGED")
                        .param("actorUserId", actorId.toString())
                        .param("from", now.minusSeconds(3600).toString())
                        .param("to", now.plusSeconds(3600).toString())
                        .param("correlationId", correlationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.events[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.events[0].actorType").value("USER"))
                .andExpect(jsonPath("$.events[0].actorUserId").value(actorId.toString()))
                .andExpect(jsonPath("$.events[0].requestId").value(correlationId))
                .andExpect(jsonPath("$.events[0].correlationId").value(correlationId))
                .andExpect(jsonPath("$.events[0].source").value("IDENTITY"))
                .andExpect(jsonPath("$.events[0].outcome").value("SUCCESS"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("password"));
        assertFalse(response.contains("secret"));
        assertFalse(response.contains("payload"));
        assertTrue(response.contains("POLICY_CHANGED"));
    }

    @Test
    void recordsAutomatedActorsWithTheirSourceAndRejectsUnboundedSearch() throws Exception {
        String correlationId = "job-" + UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID eventId = auditEvents.recordStandalone(AuditEventDraft.system(
                "KYC.AUTOMATED_SCAN_COMPLETED", "KYC_SCAN_WORKER", jobId,
                "KYC_CASE", UUID.randomUUID(), null, "PROCESSING", "UNAVAILABLE",
                AuditOutcome.UNAVAILABLE, "SCANNER_UNAVAILABLE", "SCAN_COMPLETED", correlationId));

        mockMvc.perform(get("/api/audit/events").with(authentication(auditor))
                        .param("correlationId", correlationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.events[0].actorType").value("SYSTEM"))
                .andExpect(jsonPath("$.events[0].actorUserId").doesNotExist())
                .andExpect(jsonPath("$.events[0].source").value("KYC_SCAN_WORKER"));

        mockMvc.perform(get("/api/audit/events").with(authentication(auditor)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUDIT_QUERY_INVALID"));
    }

    @Test
    void ordinaryUsersCannotReadAuditAndNoHttpMutationRouteExists() throws Exception {
        mockMvc.perform(get("/api/audit/events").with(user("ordinary")))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/audit/events/{id}", UUID.randomUUID())
                        .with(authentication(auditor)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void databaseRejectsUpdateAndDeleteOfPreviouslyWrittenEvents() {
        UUID eventId = auditEvents.recordStandalone(AuditEventDraft.system(
                "TEST.AUDIT.IMMUTABILITY", "TEST_RUNNER", UUID.randomUUID(),
                "TEST_SUBJECT", UUID.randomUUID(), null, null, "CREATED",
                AuditOutcome.SUCCESS, null, "INSERTED", "immutable-" + UUID.randomUUID()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_id = ?", Integer.class, eventId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "UPDATE audit_events SET result_code = 'ALTERED' WHERE event_id = ?", eventId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "DELETE FROM audit_events WHERE event_id = ?", eventId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_id = ? AND result_code = 'INSERTED'",
                Integer.class, eventId));
    }

    @Test
    void rejectsFreeTextAndFullNationalIdentifierAsAuditCodes() {
        assertThrows(IllegalArgumentException.class, () -> AuditEventDraft.system(
                "TEST.AUDIT.BAD", "TEST_RUNNER", null, null, null, null,
                null, null, AuditOutcome.SUCCESS, null, "01234567890123", null));
        assertThrows(IllegalArgumentException.class, () -> AuditEventDraft.system(
                "TEST.AUDIT.BAD", "TEST_RUNNER", null, null, null, null,
                null, null, AuditOutcome.SUCCESS, null, "secret value", null));
    }
}
