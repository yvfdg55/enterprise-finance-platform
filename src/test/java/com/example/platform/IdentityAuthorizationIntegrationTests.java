package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.api.CsrfTokenResponse;
import com.example.platform.identity.api.IdentityLoginRequest;
import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityPermission;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IdentityAuthorizationIntegrationTests.AuthorizationProbeController.class)
class IdentityAuthorizationIntegrationTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private IdentityDirectoryService identityDirectory;
    @Autowired private IdentityUserRepository userRepository;
    @Autowired private IdentityRoleRepository roleRepository;
    @Autowired private IdentityPermissionRepository permissionRepository;
    @Autowired private IdentityUserDetailsService userDetailsService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private UUID actorId;

    @BeforeEach
    void prepareAuthorizedActor() {
        cleanData();
        actorId = IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService, IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
    }

    @AfterEach
    void cleanUp() {
        MDC.remove("traceId");
        cleanData();
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowedRoleAndPermissionChangesAreRecordedWithActorAndTrace() {
        MDC.put("traceId", "authorization-test-trace");
        var target = identityDirectory.createPendingUser();
        var role = identityDirectory.createRole("LIMITED_REPORT_READER");
        var permission = permissionRepository.findByCode("identity:read").orElseThrow();

        identityDirectory.grantPermission(role.getId(), permission.getId());
        identityDirectory.assignRole(target.getId(), role.getId());

        assertTrue(userRepository.findWithRolesAndPermissionsById(target.getId()).orElseThrow()
                .getRoles().stream().anyMatch(assigned -> assigned.getId().equals(role.getId())));
        assertEquals(4, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE actor_user_id = ? AND request_id = ?",
                Integer.class, actorId, "authorization-test-trace"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.USER_ROLE_ASSIGNED' "
                        + "AND actor_user_id = ? AND subject_id = ? AND related_subject_id = ?",
                Integer.class, actorId, target.getId(), role.getId()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.ROLE_PERMISSION_GRANTED' "
                        + "AND actor_user_id = ? AND subject_id = ? AND related_subject_id = ?",
                Integer.class, actorId, role.getId(), permission.getId()));
    }

    @Test
    void actorCannotAssignRoleToSelfOrModifyPermissionsOfOwnRole() {
        IdentityUser actor = userRepository.findWithRolesAndPermissionsById(actorId).orElseThrow();
        IdentityRole ownRole = actor.getRoles().iterator().next();
        IdentityPermission ownedPermission = permissionRepository.findByCode("identity:read").orElseThrow();

        assertThrows(AccessDeniedException.class,
                () -> identityDirectory.grantPermission(ownRole.getId(), ownedPermission.getId()));

        IdentityRole role = identityDirectory.createRole("SELF_ASSIGN_BLOCKED");
        identityDirectory.grantPermission(role.getId(), ownedPermission.getId());
        int assignedEventsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.USER_ROLE_ASSIGNED' "
                        + "AND actor_user_id = ?", Integer.class, actorId);

        assertThrows(AccessDeniedException.class,
                () -> identityDirectory.assignRole(actorId, role.getId()));
        assertTrue(userRepository.findWithRolesAndPermissionsById(actorId).orElseThrow().getRoles().stream()
                .noneMatch(assigned -> assigned.getId().equals(role.getId())));
        assertEquals(assignedEventsBefore, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.USER_ROLE_ASSIGNED' "
                        + "AND actor_user_id = ?", Integer.class, actorId));
    }

    @Test
    void actorCannotGrantOrDelegateAPermissionTheyDoNotPossess() {
        var target = identityDirectory.createPendingUser();
        var role = identityDirectory.createRole("APPROVAL_ROLE");
        var approvalPermission = identityDirectory.createPermission("payments:approve");

        assertThrows(AccessDeniedException.class,
                () -> identityDirectory.grantPermission(role.getId(), approvalPermission.getId()));

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity_role_permissions WHERE role_id = ? AND permission_id = ?",
                Integer.class, role.getId(), approvalPermission.getId()));

        IdentityRole preexistingPrivilegedRole = roleRepository.findWithPermissionsById(role.getId()).orElseThrow();
        preexistingPrivilegedRole.grant(approvalPermission);
        roleRepository.saveAndFlush(preexistingPrivilegedRole);
        int assignedEventsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.USER_ROLE_ASSIGNED' "
                        + "AND actor_user_id = ?", Integer.class, actorId);
        assertThrows(AccessDeniedException.class,
                () -> identityDirectory.assignRole(target.getId(), role.getId()));
        assertTrue(userRepository.findWithRolesAndPermissionsById(target.getId()).orElseThrow()
                .getRoles().isEmpty());
        assertEquals(assignedEventsBefore, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'IDENTITY.AUTHORIZATION.USER_ROLE_ASSIGNED' "
                        + "AND actor_user_id = ?", Integer.class, actorId));
        assertTrue(userRepository.existsById(target.getId()));
    }

    @Test
    void missingSpecificAdministrationAuthorityIsDenied() {
        IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository, permissionRepository,
                userDetailsService, Set.of("identity:read"));
        long roleCount = roleRepository.count();

        assertThrows(AccessDeniedException.class, () -> identityDirectory.createRole("UNAUTHORIZED_ROLE"));
        assertEquals(roleCount, roleRepository.count());
    }

    @Test
    void serviceMethodDenialIsAUniformLocalized403Response() throws Exception {
        String loginId = "limited-" + UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID() + UUID.randomUUID().toString();
        IdentityUser user = identityDirectory.provisionPendingUser(loginId, password);
        identityDirectory.activateUser(user.getId());
        IdentityRole readerRole = identityDirectory.createRole("HTTP_READER_" + UUID.randomUUID().toString().replace("-", ""));
        IdentityPermission readPermission = permissionRepository.findByCode("identity:read").orElseThrow();
        identityDirectory.grantPermission(readerRole.getId(), readPermission.getId());
        identityDirectory.assignRole(user.getId(), readerRole.getId());
        SecurityContextHolder.clearContext();

        MvcResult csrfResult = mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk()).andReturn();
        CsrfTokenResponse csrf = objectMapper.readValue(csrfResult.getResponse().getContentAsByteArray(),
                CsrfTokenResponse.class);
        Cookie csrfCookie = sessionCookie(csrfResult);
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .cookie(csrfCookie)
                        .header(csrf.headerName(), csrf.token())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new IdentityLoginRequest(loginId, password))))
                .andExpect(status().isOk()).andReturn();

        mockMvc.perform(post("/api/identity/authorization-probe")
                        .cookie(sessionCookie(login))
                        .header(csrf.headerName(), csrf.token())
                        .header("Accept-Language", "ar"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("الوصول إلى هذا المورد غير مسموح."))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    private Cookie sessionCookie(MvcResult result) {
        String value = result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(header -> header.startsWith("SESSION="))
                .map(header -> header.substring("SESSION=".length()).split(";", 2)[0])
                .findFirst().orElseThrow(() -> new AssertionError("Expected session cookie"));
        return new Cookie("SESSION", value);
    }

    private void cleanData() {
        jdbcTemplate.update("DELETE FROM SPRING_SESSION");
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        userRepository.deleteAllInBatch();
        roleRepository.deleteAllInBatch();
        permissionRepository.deleteAllInBatch();
    }

    @RestController
    static class AuthorizationProbeController {
        private final IdentityDirectoryService identityDirectory;

        AuthorizationProbeController(IdentityDirectoryService identityDirectory) {
            this.identityDirectory = identityDirectory;
        }

        @PostMapping("/api/identity/authorization-probe")
        void invokeProtectedService() {
            identityDirectory.createRole("ROLE_CREATION_MUST_BE_DENIED");
        }
    }
}
