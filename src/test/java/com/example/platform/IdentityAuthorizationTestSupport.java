package com.example.platform;

import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityPermission;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

final class IdentityAuthorizationTestSupport {

    static final Set<String> ADMIN_AUTHORITIES = Set.of(
            "identity:read",
            "privacy:data:access:confidential",
            "identity:users:create",
            "identity:users:activate",
            "identity:users:status:manage",
            "identity:roles:create",
            "identity:roles:assign",
            "identity:permissions:create",
            "identity:permissions:assign");

    private IdentityAuthorizationTestSupport() {
    }

    static UUID installActor(
            IdentityUserRepository userRepository,
            IdentityRoleRepository roleRepository,
            IdentityPermissionRepository permissionRepository,
            IdentityUserDetailsService userDetailsService,
            Set<String> authorities) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        var permissions = authorities.stream()
                .map(code -> permissionRepository.findByCode(code)
                        .orElseGet(() -> permissionRepository.saveAndFlush(new IdentityPermission(code))))
                .toList();

        IdentityRole role = roleRepository.saveAndFlush(new IdentityRole("TEST_ACTOR_" + suffix));
        permissions.forEach(role::grant);
        roleRepository.saveAndFlush(role);

        String testOnlyHash = new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        IdentityUser actor = IdentityUser.pendingUser("test-actor-" + suffix, testOnlyHash);
        actor.changeStatus(IdentityUserStatus.ACTIVE);
        actor.assignRole(role);
        actor = userRepository.saveAndFlush(actor);

        var principal = userDetailsService.loadPrincipalById(actor.getId());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        return actor.getId();
    }

    /**
     * Removes disposable identity fixtures but preserves identities referenced by durable domain records.
     * In particular, approved workflow and customer-account history must never be orphaned by test cleanup.
     */
    static void cleanUnreferencedIdentityFixtures(JdbcTemplate jdbc) {
        jdbc.update("""
                DELETE FROM identity_users u
                WHERE NOT EXISTS (SELECT 1 FROM customer_profiles t WHERE t.identity_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM kyc_cases t WHERE t.applicant_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM kyc_documents t WHERE t.uploaded_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM kyc_document_requests t WHERE t.requested_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM kyc_document_reviews t
                                  WHERE t.applicant_user_id = u.id OR t.reviewer_user_id = u.id OR t.approver_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM kyc_audit_events t WHERE t.actor_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM privacy_data_requests t
                                  WHERE t.requested_by_user_id = u.id OR t.subject_user_id = u.id
                                     OR t.decided_by_user_id = u.id OR t.fulfilled_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM privacy_legal_holds t
                                  WHERE t.subject_user_id = u.id OR t.placed_by_user_id = u.id OR t.cleared_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM privacy_retention_policies t
                                  WHERE t.proposed_by_user_id = u.id OR t.approved_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM workflow_requests t
                                  WHERE t.owner_user_id = u.id OR t.created_by_user_id = u.id
                                     OR t.decision_by_user_id = u.id OR t.cancelled_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM workflow_request_steps t WHERE t.approver_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM customer_accounts t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM customer_account_workflow_actions t WHERE t.applied_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM customer_account_ledger_mappings t WHERE t.configured_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM ledger_currency_policies t WHERE t.configured_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM ledger_accounts t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM transaction_engine_operations t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM account_products t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM account_product_channel_branch_limits t
                                  WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM customer_account_product_channel_branch_limit_snapshots t
                                  WHERE t.captured_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM bank_branches t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM account_product_interest_rate_versions t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM account_product_fee_versions t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM transaction_operation_fee_quotes t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM daily_closure_runs t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM compliance_decision_audit t WHERE t.actor_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM internal_transfers t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM payment_requests t WHERE t.created_by_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM payment_card_lifecycle_events t WHERE t.actor_user_id = u.id)
                  AND NOT EXISTS (SELECT 1 FROM term_deposits t WHERE t.created_by_user_id = u.id)
                """);
        jdbc.update("DELETE FROM identity_roles r WHERE NOT EXISTS "
                + "(SELECT 1 FROM identity_user_roles ur WHERE ur.role_id = r.id)");
        jdbc.update("DELETE FROM identity_permissions p WHERE NOT EXISTS "
                + "(SELECT 1 FROM identity_role_permissions rp WHERE rp.permission_id = p.id)");
    }

}
