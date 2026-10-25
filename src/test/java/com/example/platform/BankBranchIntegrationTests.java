package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import java.util.UUID;

import com.example.platform.branch.application.BankBranchService;
import com.example.platform.branch.domain.BankBranchException;
import com.example.platform.branch.domain.BankBranchRecord;
import com.example.platform.branch.domain.BankBranchStatus;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class BankBranchIntegrationTests {

    @Autowired private BankBranchService branches;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;

    @BeforeEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsDraftBranchAndSupportsArabicAndEnglishDetails() {
        actor(Set.of("branches:create", "branches:read"));

        BankBranchRecord branch = branches.create(code(), "Cairo Main", "القاهرة الرئيسية",
                "Cairo", "القاهرة");

        assertEquals(BankBranchStatus.DRAFT, branch.status());
        assertEquals("Cairo Main", branches.get(branch.branchId()).nameEn());
        assertEquals("القاهرة", branches.getByCode(branch.branchCode()).regionAr());
    }

    @Test
    void enforcesLifecycleAndImmutableDetailsAfterActivation() {
        actor(Set.of("branches:create", "branches:update", "branches:activate", "branches:suspend"));
        BankBranchRecord branch = branches.create(code(), "Alexandria", "الإسكندرية", null, null);

        branches.updateDetails(branch.branchId(), "Alexandria Central", "الإسكندرية الرئيسية", null, null);
        assertEquals(BankBranchStatus.ACTIVE, branches.activate(branch.branchId()).status());
        assertThrows(BankBranchException.class,
                () -> branches.updateDetails(branch.branchId(), "Changed", "مغير", null, null));
        assertEquals(BankBranchStatus.SUSPENDED, branches.suspend(branch.branchId()).status());
    }

    @Test
    void rejectsInvalidLifecycleTransitions() {
        actor(Set.of("branches:create", "branches:activate", "branches:close"));
        BankBranchRecord branch = branches.create(code(), "Giza", "الجيزة", null, null);

        assertThrows(BankBranchException.class, () -> branches.close(branch.branchId()));
        branches.activate(branch.branchId());
        assertEquals(BankBranchStatus.CLOSED, branches.close(branch.branchId()).status());
        assertThrows(BankBranchException.class, () -> branches.activate(branch.branchId()));
    }

    @Test
    void requiresExplicitAuthorities() {
        actor(Set.of());
        assertThrows(AccessDeniedException.class,
                () -> branches.create(code(), "Mansoura", "المنصورة", null, null));
    }

    @Test
    void rejectsDuplicateBranchCodeAtDatabaseBoundary() {
        actor(Set.of("branches:create"));
        String code = code();
        branches.create(code, "Tanta", "طنطا", null, null);
        assertThrows(BankBranchException.class,
                () -> branches.create(code, "Tanta 2", "طنطا 2", null, null));
    }

    @Test
    void preventsDeletionAndTruncationOfBranchHistory() {
        actor(Set.of("branches:create"));
        BankBranchRecord branch = branches.create(code(), "Aswan", "أسوان", null, null);

        assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM bank_branches WHERE branch_id = ?", branch.branchId()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bank_branches WHERE branch_id = ?",
                Integer.class, branch.branchId()));
    }

    private UUID actor(Set<String> authorities) {
        UUID actorId = IdentityAuthorizationTestSupport.installActor(users, roles, permissions,
                userDetails, authorities);
        IdentityPrincipal principal = userDetails.loadPrincipalById(actorId);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        return actorId;
    }

    private String code() {
        return "BR" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }
}
