package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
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
import com.example.platform.loan.application.LoanApplicationService;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class LoanApplicationIntegrationTests {
    @Autowired private LoanApplicationService applications;
    @Autowired private WorkflowService workflows;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void submissionIsIdempotentAuditedAndRequiresDistinctWorkflowApproval() {
        UUID applicant = actor(Set.of("loans:apply:own", "loans:read:own",
                "privacy:data:access:highly_sensitive", "privacy:data:access:confidential"));
        setActor(applicant);
        String key = "loan-test-" + UUID.randomUUID();

        var submitted = applications.apply(new BigDecimal("12500.00"), "USD", 24, key);
        var replayed = applications.apply(new BigDecimal("12500.00"), "USD", 24, key);
        assertEquals(submitted.loanApplicationId(), replayed.loanApplicationId());
        assertEquals(submitted.workflowRequestId(), replayed.workflowRequestId());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> applications.apply(new BigDecimal("13000.00"), "USD", 24, key));
        assertEquals("PENDING", applications.get(submitted.loanApplicationId()).workflow().status().name());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM loan_applications WHERE loan_application_id = ?",
                Integer.class, submitted.loanApplicationId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE event_type = 'LOAN.APPLICATION_SUBMITTED'
                    AND operation_id = ? AND actor_user_id = ?
                """, Integer.class, submitted.workflowRequestId(), applicant));

        UUID reviewer = actor(Set.of("loans:review", "privacy:data:access:confidential"));
        setActor(reviewer);
        assertEquals("APPROVED", workflows.approve(submitted.workflowRequestId(), "CREDIT_REVIEW_COMPLETE")
                .status().name());

        setActor(applicant);
        assertEquals("APPROVED", applications.get(submitted.loanApplicationId()).workflow().status().name());

        UUID unrelated = actor(Set.of("loans:read:own", "privacy:data:access:highly_sensitive",
                "privacy:data:access:confidential"));
        setActor(unrelated);
        assertThrows(AccessDeniedException.class, () -> applications.get(submitted.loanApplicationId()));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM loan_applications WHERE loan_application_id = ?",
                Integer.class, submitted.loanApplicationId()) == 1);
    }

    @Test
    void concurrentReplaysCreateExactlyOneApplicationAndWorkflow() throws Exception {
        UUID applicant = actor(Set.of("loans:apply:own", "loans:read:own",
                "privacy:data:access:highly_sensitive", "privacy:data:access:confidential"));
        String key = "loan-race-" + UUID.randomUUID();
        var auth = new UsernamePasswordAuthenticationToken(userDetails.loadPrincipalById(applicant), null,
                userDetails.loadPrincipalById(applicant).getAuthorities());
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            List<Future<UUID>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(executor.submit(() -> {
                    SecurityContextHolder.getContext().setAuthentication(auth);
                    ready.countDown();
                    start.await();
                    try {
                        return applications.apply(new BigDecimal("3000.00"), "USD", 12, key).loanApplicationId();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            ready.await();
            start.countDown();
            UUID expected = futures.getFirst().get();
            for (Future<UUID> future : futures) {
                assertEquals(expected, future.get());
            }
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM loan_applications WHERE idempotency_key_hash = ?",
                    Integer.class, sha256(key)));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM workflow_requests w JOIN loan_applications l
                      ON l.workflow_request_id = w.request_id WHERE l.loan_application_id = ?
                    """, Integer.class, expected));
        }
    }

    private UUID actor(Set<String> authorities) {
        return IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails, authorities);
    }

    private void setActor(UUID actorId) {
        IdentityPrincipal principal = userDetails.loadPrincipalById(actorId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
