package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityLifecycleReason;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IdentityLifecycleIntegrationTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private IdentityDirectoryService identityDirectory;
    @Autowired private IdentityUserRepository userRepository;
    @Autowired private IdentityRoleRepository roleRepository;
    @Autowired private IdentityPermissionRepository permissionRepository;
    @Autowired private IdentityUserDetailsService userDetailsService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private UUID actorId;
    private Authentication actorAuthentication;

    @BeforeEach
    void prepareDatabaseAndActor() {
        cleanData();
        actorId = IdentityAuthorizationTestSupport.installActor(
                userRepository, roleRepository, permissionRepository, userDetailsService,
                IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
        var principal = userDetailsService.loadPrincipalById(actorId);
        actorAuthentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities());
    }

    @AfterEach
    void cleanDatabaseAndSecurityContext() {
        cleanData();
        SecurityContextHolder.clearContext();
    }

    @Test
    void authorizedSuspensionAuditsTransitionAndInvalidatesAllIndexedSessions() throws Exception {
        var target = identityDirectory.provisionPendingUser("lifecycle-" + UUID.randomUUID() + "@example.test",
                "A-long-test-only-password-" + UUID.randomUUID());
        identityDirectory.activateUser(target.getId());
        insertIndexedSession(target.getLoginId());

        var response = mockMvc.perform(patch("/api/identity/users/{id}/status", target.getId())
                        .with(authentication(currentAuthentication()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changeRequest(IdentityUserStatus.SUSPENDED, IdentityLifecycleReason.SECURITY_CONCERN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(target.getId().toString()))
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andReturn();

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM spring_session WHERE principal_name = ?", Integer.class, target.getLoginId()));
        var audit = jdbcTemplate.queryForMap("""
                SELECT actor_user_id, subject_id AS target_user_id, previous_state AS previous_status,
                       new_state AS new_status, reason_code, request_id AS trace_id, occurred_at
                FROM audit_events
                WHERE event_type = 'IDENTITY.USER_STATUS_CHANGED' AND subject_id = ? AND new_state = 'SUSPENDED'
                """, target.getId());
        assertEquals(actorId, audit.get("actor_user_id"));
        assertEquals(target.getId(), audit.get("target_user_id"));
        assertEquals("ACTIVE", audit.get("previous_status"));
        assertEquals("SUSPENDED", audit.get("new_status"));
        assertEquals("SECURITY_CONCERN", audit.get("reason_code"));
        assertEquals(response.getResponse().getHeader("X-Trace-Id"), audit.get("trace_id"));
        assertNotEquals(null, audit.get("occurred_at"));

        insertIndexedSession(target.getLoginId());
        change(target.getId(), IdentityUserStatus.CLOSED, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM spring_session WHERE principal_name = ?", Integer.class, target.getLoginId()));
    }

    @Test
    void closedAccountIsTerminalAndTransitionErrorIsLocalized() throws Exception {
        var target = identityDirectory.createPendingUser();
        change(target.getId(), IdentityUserStatus.CLOSED, IdentityLifecycleReason.USER_REQUEST)
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/identity/users/{id}/status", target.getId())
                        .with(authentication(currentAuthentication()))
                        .with(csrf())
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changeRequest(IdentityUserStatus.ACTIVE, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDENTITY_STATUS_TRANSITION_INVALID"))
                .andExpect(jsonPath("$.message").value("انتقال حالة المستخدم المطلوب غير مسموح به."));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.USER_STATUS_CHANGED' AND subject_id = ?",
                Integer.class, target.getId()));
    }

    @Test
    void unauthenticatedOrInsufficientlyAuthorizedCallsAreRejected() throws Exception {
        var target = identityDirectory.createPendingUser();
        String payload = changeRequest(IdentityUserStatus.CLOSED, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW);

        SecurityContextHolder.clearContext();
        mockMvc.perform(patch("/api/identity/users/{id}/status", target.getId())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/identity/users/{id}/status", target.getId())
                        .with(user("reader").authorities(new SimpleGrantedAuthority("identity:read")))
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.USER_STATUS_CHANGED' AND subject_id = ?",
                Integer.class, target.getId()));
    }

    @Test
    void administratorCannotSuspendOrCloseTheirOwnAccount() throws Exception {
        mockMvc.perform(patch("/api/identity/users/{id}/status", actorId)
                        .with(authentication(currentAuthentication()))
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(changeRequest(IdentityUserStatus.CLOSED, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW)))
                .andExpect(status().isForbidden());

        assertEquals(IdentityUserStatus.ACTIVE, userRepository.findById(actorId).orElseThrow().getStatus());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.USER_STATUS_CHANGED' AND subject_id = ?",
                Integer.class, actorId));
    }

    @Test
    void missingUserReturnsNotFoundWithoutCreatingAuditEntry() throws Exception {
        UUID missingUserId = UUID.randomUUID();
        mockMvc.perform(patch("/api/identity/users/{id}/status", missingUserId)
                        .with(authentication(currentAuthentication()))
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(changeRequest(IdentityUserStatus.CLOSED, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.USER_STATUS_CHANGED' AND subject_id = ?",
                Integer.class, missingUserId));
    }

    private org.springframework.test.web.servlet.ResultActions change(
            UUID targetId, IdentityUserStatus status, IdentityLifecycleReason reason) throws Exception {
        return mockMvc.perform(patch("/api/identity/users/{id}/status", targetId)
                .with(authentication(currentAuthentication())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(changeRequest(status, reason)));
    }

    private String changeRequest(IdentityUserStatus status, IdentityLifecycleReason reason) throws Exception {
        return objectMapper.writeValueAsString(new com.example.platform.identity.api.IdentityStatusChangeRequest(status, reason));
    }

    private Authentication currentAuthentication() {
        return actorAuthentication;
    }

    private void insertIndexedSession(String principalName) {
        long now = Instant.now().toEpochMilli();
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO spring_session
                    (primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, id, now, now, 600, now + 600_000, principalName);
    }

    private void cleanData() {
        jdbcTemplate.update("DELETE FROM spring_session");
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        userRepository.deleteAllInBatch();
        roleRepository.deleteAllInBatch();
        permissionRepository.deleteAllInBatch();
    }
}
