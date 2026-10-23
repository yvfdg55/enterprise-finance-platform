package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.example.platform.identity.api.CsrfTokenResponse;
import com.example.platform.identity.api.IdentityLoginRequest;
import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityLifecycleReason;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(properties = {
        "spring.session.timeout=2s",
        "identity.auth.rate-limit.max-attempts=2",
        "identity.auth.rate-limit.window=30s"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IdentityAuthenticationIntegrationTests.ProtectedProbeController.class)
class IdentityAuthenticationIntegrationTests {

    private static final String LOGIN_ID = "reader@example.test";
    private static final String RAW_PASSWORD = randomPassword();
    private static final String INVALID_PASSWORD = randomPassword();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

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
    void clearBeforeTest() {
        clearSessionAndIdentityData();
        IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService, IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
    }

    @AfterEach
    void clearAfterTest() {
        clearSessionAndIdentityData();
        SecurityContextHolder.clearContext();
    }

    @Test
    void successfulLoginCreatesRotatedSessionAndPermissionAccess() throws Exception {
        UUID userId = provisionActiveReader();
        CsrfMaterial csrfMaterial = obtainCsrf("198.51.100.10");

        MvcResult loginResult = performLogin(LOGIN_ID, RAW_PASSWORD, csrfMaterial, "198.51.100.10")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andReturn();

        Cookie authenticatedSession = sessionCookie(loginResult);
        assertNotEquals(csrfMaterial.sessionCookie().getValue(), authenticatedSession.getValue(),
                "Session ID must rotate when authentication succeeds");
        String loginJson = loginResult.getResponse().getContentAsString();
        assertTrue(!loginJson.contains(RAW_PASSWORD));
        assertTrue(loginResult.getResponse().getHeaders("Set-Cookie").stream()
                .anyMatch(value -> value.contains("HttpOnly") && value.contains("SameSite=Strict")));

        mockMvc.perform(get("/api/identity/private-probe").cookie(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("protected identity data"))
                .andExpect(jsonPath("$.credentialsCleared").value(true));
    }

    @Test
    void wrongPasswordAndUnknownLoginIdReturnIdenticalGenericMessages() throws Exception {
        provisionActiveReader();
        CsrfMaterial csrfA = obtainCsrf("198.51.100.20");
        CsrfMaterial csrfB = obtainCsrf("198.51.100.21");

        String knownUserFailure = performLogin(LOGIN_ID, INVALID_PASSWORD, csrfA, "198.51.100.20")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        String unknownUserFailure = performLogin("missing@example.test", INVALID_PASSWORD, csrfB,
                "198.51.100.21")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();

        var knownError = objectMapper.readTree(knownUserFailure);
        var unknownError = objectMapper.readTree(unknownUserFailure);
        assertTrue(knownError.get("message").asText().equals(unknownError.get("message").asText()));
        assertTrue(knownError.get("message").asText().contains("Invalid login identifier or password"));
        assertTrue(!knownUserFailure.contains(LOGIN_ID));
        assertTrue(!knownUserFailure.contains(INVALID_PASSWORD));

        String arabicRequest = objectMapper.writeValueAsString(
                new IdentityLoginRequest("missing@example.test", INVALID_PASSWORD));
        mockMvc.perform(post("/api/auth/login")
                        .cookie(csrfB.sessionCookie())
                        .header(csrfB.headerName(), csrfB.token())
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(arabicRequest)
                        .with(remoteAddress("198.51.100.22")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("معرف الدخول أو كلمة المرور غير صحيحة."));
    }

    @Test
    void logoutInvalidatesSessionAndRequiresCsrf() throws Exception {
        provisionActiveReader();
        CsrfMaterial csrfMaterial = obtainCsrf("198.51.100.30");
        Cookie authenticatedSession = sessionCookie(performLogin(LOGIN_ID, RAW_PASSWORD, csrfMaterial,
                "198.51.100.30").andExpect(status().isOk()).andReturn());

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(authenticatedSession)
                        .header(csrfMaterial.headerName(), csrfMaterial.token()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/identity/private-probe").cookie(authenticatedSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredSessionCannotBeReused() throws Exception {
        provisionActiveReader();
        CsrfMaterial csrfMaterial = obtainCsrf("198.51.100.40");
        Cookie authenticatedSession = sessionCookie(performLogin(LOGIN_ID, RAW_PASSWORD, csrfMaterial,
                "198.51.100.40").andExpect(status().isOk()).andReturn());

        Thread.sleep(2500);
        mockMvc.perform(get("/api/identity/private-probe").cookie(authenticatedSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingSuspendedAndClosedUsersCannotStartAuthenticatedSessions() throws Exception {
        String loginId = "lifecycle-" + UUID.randomUUID() + "@example.test";
        var user = identityDirectory.provisionPendingUser(loginId, RAW_PASSWORD);

        CsrfMaterial pendingCsrf = obtainCsrf("198.51.100.60");
        performLogin(loginId, RAW_PASSWORD, pendingCsrf, "198.51.100.60")
                .andExpect(status().isUnauthorized());
        installAdminActor();

        identityDirectory.activateUser(user.getId());
        identityDirectory.changeStatus(user.getId(), IdentityUserStatus.SUSPENDED,
                IdentityLifecycleReason.SECURITY_CONCERN);
        CsrfMaterial suspendedCsrf = obtainCsrf("198.51.100.61");
        performLogin(loginId, RAW_PASSWORD, suspendedCsrf, "198.51.100.61")
                .andExpect(status().isUnauthorized());
        installAdminActor();

        identityDirectory.changeStatus(user.getId(), IdentityUserStatus.ACTIVE,
                IdentityLifecycleReason.ADMINISTRATIVE_REVIEW);
        identityDirectory.changeStatus(user.getId(), IdentityUserStatus.CLOSED,
                IdentityLifecycleReason.USER_REQUEST);
        CsrfMaterial closedCsrf = obtainCsrf("198.51.100.62");
        performLogin(loginId, RAW_PASSWORD, closedCsrf, "198.51.100.62")
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfIsRequiredForLoginAndRateLimitBlocksAfterConfiguredAttempts() throws Exception {
        SecurityContextHolder.clearContext();
        String json = objectMapper.writeValueAsString(new IdentityLoginRequest(LOGIN_ID, INVALID_PASSWORD));
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isForbidden());

        CsrfMaterial csrfMaterial = obtainCsrf("198.51.100.50");
        for (int attempt = 0; attempt < 2; attempt++) {
            performLogin(LOGIN_ID, INVALID_PASSWORD, csrfMaterial, "198.51.100.50")
                    .andExpect(status().isUnauthorized());
        }
        performLogin(LOGIN_ID, INVALID_PASSWORD, csrfMaterial, "198.51.100.50")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("LOGIN_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value("Too many sign-in attempts. Try again later."));
    }

    private UUID provisionActiveReader() {
        var user = identityDirectory.provisionPendingUser(LOGIN_ID, RAW_PASSWORD);
        identityDirectory.activateUser(user.getId());
        var role = identityDirectory.createRole("REPORT_READER");
        var permission = permissionRepository.findByCode("identity:read")
                .orElseGet(() -> identityDirectory.createPermission("identity:read"));
        identityDirectory.grantPermission(role.getId(), permission.getId());
        identityDirectory.assignRole(user.getId(), role.getId());
        var persistedUser = identityDirectory.findUser(user.getId()).orElseThrow();
        assertNotNull(persistedUser.getPasswordHash());
        assertTrue(!persistedUser.getPasswordHash().equals(RAW_PASSWORD));
        assertTrue(persistedUser.getPasswordHash().matches("^\\$2[aby]\\$12\\$.*"));
        SecurityContextHolder.clearContext();
        return user.getId();
    }

    private void installAdminActor() {
        IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService, IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
    }

    private CsrfMaterial obtainCsrf(String remoteAddress) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/auth/csrf").with(remoteAddress(remoteAddress)))
                .andExpect(status().isOk())
                .andReturn();
        CsrfTokenResponse response = objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), CsrfTokenResponse.class);
        return new CsrfMaterial(response.headerName(), response.token(), sessionCookie(result));
    }

    private org.springframework.test.web.servlet.ResultActions performLogin(
            String loginId,
            String password,
            CsrfMaterial csrfMaterial,
            String remoteAddress) throws Exception {
        String json = objectMapper.writeValueAsString(new IdentityLoginRequest(loginId, password));
        return mockMvc.perform(post("/api/auth/login")
                .cookie(csrfMaterial.sessionCookie())
                .header(csrfMaterial.headerName(), csrfMaterial.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .with(remoteAddress(remoteAddress)));
    }

    private Cookie sessionCookie(MvcResult result) {
        String value = result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(header -> header.startsWith("SESSION="))
                .map(header -> header.substring("SESSION=".length()).split(";", 2)[0])
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected Spring Session cookie"));
        return new Cookie("SESSION", value);
    }

    private RequestPostProcessor remoteAddress(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private void clearSessionAndIdentityData() {
        jdbcTemplate.update("DELETE FROM SPRING_SESSION");
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        userRepository.deleteAllInBatch();
        roleRepository.deleteAllInBatch();
        permissionRepository.deleteAllInBatch();
    }

    private static String randomPassword() {
        return UUID.randomUUID().toString() + UUID.randomUUID().toString();
    }

    private record CsrfMaterial(String headerName, String token, Cookie sessionCookie) {
    }

    @RestController
    static class ProtectedProbeController {

        @GetMapping("/api/identity/private-probe")
        java.util.Map<String, Object> protectedIdentityData() {
            var principal = (com.example.platform.identity.authentication.IdentityPrincipal)
                    org.springframework.security.core.context.SecurityContextHolder.getContext()
                            .getAuthentication().getPrincipal();
            return java.util.Map.of(
                    "content", "protected identity data",
                    "credentialsCleared", principal.getPassword() == null);
        }
    }
}
