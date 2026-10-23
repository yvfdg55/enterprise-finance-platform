package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.api.WorkflowPolicyDefinitionRequest;
import com.example.platform.workflow.api.WorkflowPolicyStepDefinition;
import com.example.platform.workflow.application.WorkflowPolicyService;
import com.example.platform.workflow.application.WorkflowService;
import com.example.platform.workflow.domain.WorkflowException;
import com.example.platform.workflow.domain.WorkflowRequestStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WorkflowIntegrationTests {

    private static final String GENERIC_POLICY = "GENERIC_CHANGE";
    private static final Set<String> REQUESTER_AUTHORITIES = Set.of(
            "workflow:requests:create", "privacy:data:access:confidential");
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            "workflow:approve:generic", "privacy:data:access:confidential");
    private static final Set<String> POLICY_MANAGER_AUTHORITIES = Set.of(
            "workflow:policies:manage", "privacy:data:access:confidential");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private WorkflowService workflows;
    @Autowired private WorkflowPolicyService policies;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;

    @BeforeEach
    void clearWorkflowData() {
        jdbc.update("""
                DELETE FROM workflow_request_steps WHERE request_id IN (
                    SELECT request_id FROM workflow_requests
                    WHERE policy_code = ? OR policy_code LIKE 'TWO_STEP_%')
                """, GENERIC_POLICY);
        jdbc.update("DELETE FROM workflow_requests WHERE policy_code = ? OR policy_code LIKE 'TWO_STEP_%'",
                GENERIC_POLICY);
        jdbc.update("DELETE FROM workflow_policies WHERE policy_code LIKE 'TWO_STEP_%'");
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void clearSecurityContext() {
        clearWorkflowData();
    }

    @Test
    void createsAndAuditsRequestAndBlocksCreatorEvenWithApprovalAuthority() throws Exception {
        UUID requesterId = actor(Set.of("workflow:requests:create", "workflow:approve:generic",
                "privacy:data:access:confidential"));
        Authentication requester = authenticationFor(requesterId);
        UUID resourceId = UUID.randomUUID();
        String requestJson = objectMapper.writeValueAsString(new CreateWorkflowRequest(
                GENERIC_POLICY, resourceId, null, "POLICY_CHANGE", 30));

        var created = mockMvc.perform(post("/api/workflows/requests")
                        .with(authentication(requester)).with(csrf())
                        .contentType("application/json").content(requestJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.requestType").value("GENERIC_CHANGE"))
                .andExpect(jsonPath("$.resourceId").value(resourceId.toString()))
                .andReturn();
        UUID requestId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsByteArray())
                .get("requestId").asText());

        mockMvc.perform(post("/api/workflows/requests/{id}/approve", requestId)
                        .with(authentication(requester)).with(csrf())
                        .header("Accept-Language", "ar")
                        .contentType("application/json").content("{\"reasonCode\":\"APPROVED\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("الوصول إلى هذا المورد غير مسموح."));

        assertEquals("PENDING", jdbc.queryForObject(
                "SELECT status FROM workflow_requests WHERE request_id = ?", String.class, requestId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'WORKFLOW.REQUEST_CREATED'
                  AND actor_user_id = ? AND operation_id = ? AND reason_code = 'POLICY_CHANGE'
                """, Integer.class, requesterId, requestId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'WORKFLOW.DECISION_DENIED'
                  AND actor_user_id = ? AND operation_id = ? AND outcome = 'DENIED'
                  AND reason_code = 'SELF_APPROVAL_BLOCKED'
                """, Integer.class, requesterId, requestId));
    }

    @Test
    void supportsOrderedApprovalLevelsAndPreventsConflictingRepeatDecisions() {
        String policyCode = "TWO_STEP_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        UUID requesterId = actor(REQUESTER_AUTHORITIES);
        UUID firstId = actor(Set.of("workflow:approve:first", "privacy:data:access:confidential"));
        UUID secondId = actor(Set.of("workflow:approve:second", "privacy:data:access:confidential"));
        UUID managerId = actor(POLICY_MANAGER_AUTHORITIES);
        setActor(managerId);
        policies.createPolicy(new WorkflowPolicyDefinitionRequest(policyCode, "RECORD_CHANGE", "TEST_RESOURCE",
                "workflow:requests:create", 60, true, List.of(
                        new WorkflowPolicyStepDefinition("workflow:approve:first"),
                        new WorkflowPolicyStepDefinition("workflow:approve:second"))));

        UUID requestId = create(policyCode, requesterId, 60).requestId();

        setActor(firstId);
        var afterFirst = workflows.approve(requestId, "LEVEL_ONE_OK");
        assertEquals(WorkflowRequestStatus.PENDING, afterFirst.status());
        assertEquals(2, afterFirst.currentStep());
        assertEquals("APPROVED", afterFirst.approvalSteps().getFirst().status().name());

        setActor(secondId);
        var finalResult = workflows.approve(requestId, "LEVEL_TWO_OK");
        assertEquals(WorkflowRequestStatus.APPROVED, finalResult.status());
        assertEquals(secondId, finalResult.decisionByUserId());
        assertNotEquals(requesterId, finalResult.decisionByUserId());
        assertThrows(WorkflowException.class, () -> workflows.reject(requestId, "CONFLICTING_DECISION"));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'WORKFLOW.REQUEST_APPROVED'
                  AND operation_id = ? AND actor_user_id = ?
                """, Integer.class, requestId, secondId));
    }

    @Test
    void requestIdentifiersDoNotBypassReadOrDecisionAuthorities() throws Exception {
        UUID requesterId = actor(REQUESTER_AUTHORITIES);
        UUID requestId = create(GENERIC_POLICY, requesterId, 60).requestId();
        UUID unrelatedId = actor(Set.of());
        setActor(unrelatedId);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> workflows.get(requestId));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> workflows.approve(requestId, "UNAUTHORIZED"));
        assertEquals("PENDING", jdbc.queryForObject(
                "SELECT status FROM workflow_requests WHERE request_id = ?", String.class, requestId));

        mockMvc.perform(get("/api/workflows/requests").with(user("non-identity-user")))
                .andExpect(status().isForbidden());
    }

    @Test
    void supportsRejectionCancellationAndAutomaticExpiry() {
        UUID requesterId = actor(REQUESTER_AUTHORITIES);
        UUID approverId = actor(APPROVER_AUTHORITIES);
        UUID rejectedId = create(GENERIC_POLICY, requesterId, 60).requestId();
        setActor(approverId);
        var rejected = workflows.reject(rejectedId, "INFORMATION_INCOMPLETE");
        assertEquals(WorkflowRequestStatus.REJECTED, rejected.status());
        assertThrows(WorkflowException.class, () -> workflows.approve(rejectedId, "LATE_APPROVAL"));

        setActor(requesterId);
        UUID cancelledId = create(GENERIC_POLICY, requesterId, 60).requestId();
        assertEquals(WorkflowRequestStatus.CANCELLED, workflows.cancel(cancelledId, "WITHDRAWN").status());

        UUID expiringId = create(GENERIC_POLICY, requesterId, 1).requestId();
        jdbc.update("UPDATE workflow_requests SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE request_id = ?",
                expiringId);
        assertEquals(1, workflows.expireDueRequests());
        assertEquals("CANCELLED", jdbc.queryForObject(
                "SELECT status FROM workflow_requests WHERE request_id = ?", String.class, expiringId));
        assertEquals("EXPIRED", jdbc.queryForObject(
                "SELECT cancellation_reason_code FROM workflow_requests WHERE request_id = ?", String.class, expiringId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'WORKFLOW.REQUEST_EXPIRED'
                  AND operation_id = ? AND actor_type = 'SYSTEM'
                """, Integer.class, expiringId));
    }

    @Test
    void concurrentApprovalsProduceExactlyOneFinalDecision() throws Exception {
        UUID requesterId = actor(REQUESTER_AUTHORITIES);
        UUID firstApproverId = actor(APPROVER_AUTHORITIES);
        UUID secondApproverId = actor(APPROVER_AUTHORITIES);
        UUID requestId = create(GENERIC_POLICY, requesterId, 60).requestId();
        Authentication first = authenticationFor(firstApproverId);
        Authentication second = authenticationFor(secondApproverId);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Boolean> firstResult = executor.submit(() -> compete(first, requestId, ready, start));
            Future<Boolean> secondResult = executor.submit(() -> compete(second, requestId, ready, start));
            ready.await();
            start.countDown();
            assertNotEquals(firstResult.get(), secondResult.get(),
                    "exactly one concurrent decision must win");
        }

        assertEquals("APPROVED", jdbc.queryForObject(
                "SELECT status FROM workflow_requests WHERE request_id = ?", String.class, requestId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM workflow_requests WHERE request_id = ? AND status IN ('APPROVED','REJECTED')
                """, Integer.class, requestId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE operation_id = ?
                  AND event_type IN ('WORKFLOW.REQUEST_APPROVED','WORKFLOW.REQUEST_REJECTED')
                """, Integer.class, requestId));
    }

    @Test
    void policyManagementAndWorkflowRoutesRequireTheirSpecificPermissions() throws Exception {
        UUID requesterId = actor(REQUESTER_AUTHORITIES);
        Authentication requester = authenticationFor(requesterId);
        mockMvc.perform(get("/api/workflows/policies").with(authentication(requester)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/workflows/requests").with(user("non-identity-user")))
                .andExpect(status().isForbidden());
    }

    private WorkflowRequestResponseHolder create(String policyCode, UUID requesterId, int expiryMinutes) {
        setActor(requesterId);
        var response = workflows.create(new CreateWorkflowRequest(policyCode, UUID.randomUUID(), null,
                "CHANGE_REQUESTED", expiryMinutes));
        return new WorkflowRequestResponseHolder(response.requestId());
    }

    private boolean compete(Authentication authentication, UUID requestId,
            CountDownLatch ready, CountDownLatch start) throws Exception {
        SecurityContextHolder.clearContext();
        SecurityContextHolder.getContext().setAuthentication(authentication);
        ready.countDown();
        start.await();
        try {
            workflows.approve(requestId, "APPROVED_CONCURRENTLY");
            return true;
        } catch (WorkflowException expectedConflict) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID actor(Set<String> authorities) {
        UUID actorId = IdentityAuthorizationTestSupport.installActor(users, roles, permissions,
                userDetails, authorities);
        return actorId;
    }

    private Authentication authenticationFor(UUID actorId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(actorId);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private void setActor(UUID actorId) {
        SecurityContextHolder.clearContext();
        SecurityContextHolder.getContext().setAuthentication(authenticationFor(actorId));
    }

    private record WorkflowRequestResponseHolder(UUID requestId) { }
}
