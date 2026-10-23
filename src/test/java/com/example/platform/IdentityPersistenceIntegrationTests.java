package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class IdentityPersistenceIntegrationTests {

    @Autowired
    private IdentityDirectoryService identityDirectory;

    @Autowired
    private IdentityUserRepository userRepository;

    @Autowired
    private IdentityRoleRepository roleRepository;

    @Autowired
    private IdentityPermissionRepository permissionRepository;

    @Autowired
    private IdentityUserDetailsService userDetailsService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanIdentityTestData() {
        deleteIdentityTestData();
        IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService, IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
    }

    @AfterEach
    void cleanIdentityTestDataAfterTest() {
        deleteIdentityTestData();
        SecurityContextHolder.clearContext();
    }

    private void deleteIdentityTestData() {
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        userRepository.deleteAllInBatch();
        roleRepository.deleteAllInBatch();
        permissionRepository.deleteAllInBatch();
    }

    @Test
    void newUserHasUniqueIdPendingStateAndNoRoles() {
        var created = identityDirectory.createPendingUser();

        var persisted = identityDirectory.findUser(created.getId()).orElseThrow();
        assertNotNull(persisted.getId());
        assertEquals(IdentityUserStatus.PENDING_ACTIVATION, persisted.getStatus());
        assertNotNull(persisted.getCreatedAt());
        assertTrue(persisted.getRoles().isEmpty());
    }

    @Test
    void roleAndPermissionAreStoredSeparatelyAndAssignedExplicitly() {
        long initialRoleCount = roleRepository.count();
        long initialPermissionCount = permissionRepository.count();
        var user = identityDirectory.createPendingUser();
        var role = identityDirectory.createRole("REPORT_READER");
        var permission = permissionRepository.findByCode("identity:read").orElseThrow();

        identityDirectory.grantPermission(role.getId(), permission.getId());
        identityDirectory.assignRole(user.getId(), role.getId());

        var persistedUser = identityDirectory.findUser(user.getId()).orElseThrow();
        var assignedRole = persistedUser.getRoles().iterator().next();
        assertEquals("REPORT_READER", assignedRole.getCode());
        assertEquals(initialRoleCount + 1, roleRepository.count());
        assertEquals(initialPermissionCount, permissionRepository.count());
        assertTrue(assignedRole.getPermissions().stream()
                .anyMatch(savedPermission -> savedPermission.getCode().equals("identity:read")));
    }
}
