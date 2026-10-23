package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.bastiaanjansen.otp.TOTPGenerator;
import com.example.platform.identity.api.CsrfTokenResponse;
import com.example.platform.identity.api.IdentityLoginRequest;
import com.example.platform.identity.api.MfaChallengeResponse;
import com.example.platform.identity.api.MfaChallengeVerifyRequest;
import com.example.platform.identity.api.MfaEnrollmentConfirmRequest;
import com.example.platform.identity.api.MfaEnrollmentConfirmResponse;
import com.example.platform.identity.api.MfaEnrollmentStartResponse;
import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.mfa.domain.IdentityMfaFactor;
import com.example.platform.identity.mfa.domain.MfaFactorStatus;
import com.example.platform.identity.mfa.persistence.IdentityMfaFactorRepository;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "identity.auth.rate-limit.max-attempts=3",
        "identity.auth.rate-limit.window=30s",
        "identity.mfa.required-roles=REPORT_READER",
        "identity.mfa.challenge-ttl=5m",
        "identity.mfa.enrollment-pending-ttl=5m"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IdentityAuthenticationIntegrationTests.ProtectedProbeController.class)
class IdentityMfaIntegrationTests {
    private static final String LOGIN_ID = "mfa.reader@example.test";
    private static final String TEST_KEYRING = "test-key=" + randomBase64Key();
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(10);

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
    private IdentityMfaFactorRepository factorRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void encryptionKey(DynamicPropertyRegistry registry) {
        registry.add("identity.mfa.keyring", () -> TEST_KEYRING);
        registry.add("identity.mfa.active-key-id", () -> "test-key");
    }

    @BeforeEach
    void cleanBefore() {
        cleanData();
        IdentityAuthorizationTestSupport.installActor(userRepository, roleRepository,
                permissionRepository, userDetailsService, IdentityAuthorizationTestSupport.ADMIN_AUTHORITIES);
    }

    @AfterEach
    void cleanAfter() {
        cleanData();
        SecurityContextHolder.clearContext();
    }

    @Test
    void enrollmentNeedsPossessionProofAndStoresOnlyEncryptedSecretAndRecoveryHashes() throws Exception {
        TestUser user = provisionUser(false);
        CsrfMaterial csrf = obtainCsrf(nextIp());
        MvcResult login = performLogin(user, csrf, nextIp()).andExpect(status().isOk()).andReturn();
        Cookie session = currentSession(login, csrf.sessionCookie());

        String enrollmentIp = nextIp();
        MfaEnrollmentStartResponse start = startEnrollment(session, csrf, enrollmentIp);
        IdentityMfaFactor pending = factorRepository.findByUserId(user.id()).orElseThrow();
        assertEquals(MfaFactorStatus.PENDING, pending.getStatus());
        assertNotEquals(start.secret(), pending.getSecretCiphertext());
        assertFalse(pending.getSecretCiphertext().contains(start.secret()));
        assertTrue(pending.getSecretCiphertext().startsWith("v1.test-key."));

        String invalid = invalidCode(start.secret());
        mockMvc.perform(post("/api/auth/mfa/enrollment/confirm")
                        .cookie(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new MfaEnrollmentConfirmRequest(invalid)))
                        .with(remoteAddress(enrollmentIp)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MFA_INVALID_ENROLLMENT_CODE"));
        assertEquals(MfaFactorStatus.PENDING,
                factorRepository.findByUserId(user.id()).orElseThrow().getStatus());
        assertEquals(0, countRecoveryCodes(user.id()));

        MvcResult confirmation = confirmEnrollment(session, csrf, enrollmentIp, currentCode(start.secret()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andReturn();
        MfaEnrollmentConfirmResponse response = objectMapper.readValue(
                confirmation.getResponse().getContentAsByteArray(), MfaEnrollmentConfirmResponse.class);
        assertEquals(MfaFactorStatus.ENABLED,
                factorRepository.findByUserId(user.id()).orElseThrow().getStatus());
        assertEquals(10, response.recoveryCodes().size());
        assertFalse(confirmation.getResponse().getContentAsString().contains(start.secret()));
        assertEquals(10, countRecoveryCodes(user.id()));
        String firstCode = response.recoveryCodes().getFirst();
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity_mfa_recovery_codes WHERE user_id = ? AND code_hash = ?",
                Integer.class, user.id(), hashRecoveryCode(firstCode)));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity_mfa_recovery_codes WHERE user_id = ? AND code_hash = ?",
                Integer.class, user.id(), firstCode));
        assertTrue(confirmation.getResponse().getHeader("Cache-Control").contains("no-store"));
    }

    @Test
    void requiredRoleCannotReachProtectedApiUntilEnrollmentAndTotpChallengeComplete() throws Exception {
        TestUser user = provisionUser(true);
        CsrfMaterial setupCsrf = obtainCsrf(nextIp());
        MvcResult setupLogin = performLogin(user, setupCsrf, nextIp())
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("MFA_ENROLLMENT_REQUIRED"))
                .andReturn();
        Cookie setupSession = currentSession(setupLogin, setupCsrf.sessionCookie());
        mockMvc.perform(get("/api/identity/private-probe").cookie(setupSession))
                .andExpect(status().isForbidden());

        String enrollmentIp = nextIp();
        MfaEnrollmentStartResponse enrollment = startEnrollment(setupSession, setupCsrf, enrollmentIp);
        MvcResult enabled = confirmEnrollment(setupSession, setupCsrf, enrollmentIp,
                currentCode(enrollment.secret())).andExpect(status().isOk()).andReturn();
        Cookie enabledSession = currentSession(enabled, setupSession);
        mockMvc.perform(get("/api/identity/private-probe").cookie(enabledSession))
                .andExpect(status().isOk());

        String loginIp = nextIp();
        CsrfMaterial loginCsrf = obtainCsrf(loginIp);
        MvcResult challenged = performLogin(user, loginCsrf, loginIp)
                .andExpect(status().isAccepted())
                .andReturn();
        MfaChallengeResponse challenge = objectMapper.readValue(
                challenged.getResponse().getContentAsByteArray(), MfaChallengeResponse.class);
        Cookie challengeSession = currentSession(challenged, loginCsrf.sessionCookie());
        mockMvc.perform(get("/api/identity/private-probe").cookie(challengeSession))
                .andExpect(status().isUnauthorized());

        String invalid = invalidCode(enrollment.secret());
        mockMvc.perform(verifyRequest(challenge, challengeSession, loginCsrf, invalid, loginIp)
                        .header("Accept-Language", "ar"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MFA_INVALID_CHALLENGE"))
                .andExpect(jsonPath("$.message").value("رمز التحقق متعدد العوامل غير صالح أو منتهي الصلاحية."));

        MvcResult verified = mockMvc.perform(verifyRequest(
                        challenge, challengeSession, loginCsrf,
                        nextUnusedCode(user.id(), enrollment.secret()), loginIp))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user.id().toString()))
                .andReturn();
        mockMvc.perform(get("/api/identity/private-probe")
                        .cookie(currentSession(verified, challengeSession)))
                .andExpect(status().isOk());
    }

    @Test
    void recoveryCodeIsConsumedOnceAndReuseCannotCompleteAnotherLogin() throws Exception {
        TestUser user = provisionUser(true);
        Enrollment enrollment = enroll(user);
        String recoveryCode = enrollment.recoveryCodes().getFirst();

        String firstIp = nextIp();
        CsrfMaterial firstCsrf = obtainCsrf(firstIp);
        MvcResult firstLogin = performLogin(user, firstCsrf, firstIp).andExpect(status().isAccepted()).andReturn();
        MfaChallengeResponse firstChallenge = challengeFrom(firstLogin);
        Cookie firstSession = currentSession(firstLogin, firstCsrf.sessionCookie());
        MvcResult firstVerification = mockMvc.perform(
                        verifyRequest(firstChallenge, firstSession, firstCsrf, recoveryCode, firstIp))
                .andExpect(status().isOk()).andReturn();
        assertEquals(9, countRecoveryCodes(user.id()));
        mockMvc.perform(get("/api/identity/private-probe")
                        .cookie(currentSession(firstVerification, firstSession)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(currentSession(firstVerification, firstSession))
                        .header(firstCsrf.headerName(), firstCsrf.token()))
                .andExpect(status().isNoContent());

        String secondIp = nextIp();
        CsrfMaterial secondCsrf = obtainCsrf(secondIp);
        MvcResult secondLogin = performLogin(user, secondCsrf, secondIp).andExpect(status().isAccepted()).andReturn();
        MfaChallengeResponse secondChallenge = challengeFrom(secondLogin);
        Cookie secondSession = currentSession(secondLogin, secondCsrf.sessionCookie());
        mockMvc.perform(verifyRequest(secondChallenge, secondSession, secondCsrf, recoveryCode, secondIp))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MFA_INVALID_CHALLENGE"));
        assertEquals(9, countRecoveryCodes(user.id()));
    }

    @Test
    void expiredTotpIsRejectedButCurrentCodeWorksAndCannotBeReplayed() throws Exception {
        TestUser user = provisionUser(false);
        Enrollment enrollment = enroll(user);
        String loginIp = nextIp();
        CsrfMaterial csrf = obtainCsrf(loginIp);
        MvcResult login = performLogin(user, csrf, loginIp).andExpect(status().isAccepted()).andReturn();
        MfaChallengeResponse challenge = challengeFrom(login);
        Cookie session = currentSession(login, csrf.sessionCookie());
        String expiredCode = expiredCode(enrollment.secret());
        mockMvc.perform(verifyRequest(challenge, session, csrf, expiredCode, loginIp)
                        .header("Accept-Language", "en"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("The multi-factor verification code is invalid or expired."));

        String current = nextUnusedCode(user.id(), enrollment.secret());
        MvcResult verified = mockMvc.perform(verifyRequest(challenge, session, csrf, current, loginIp))
                .andExpect(status().isOk()).andReturn();
        assertNotNull(verified);

        String replayIp = nextIp();
        CsrfMaterial replayCsrf = obtainCsrf(replayIp);
        MvcResult replayLogin = performLogin(user, replayCsrf, replayIp).andExpect(status().isAccepted()).andReturn();
        mockMvc.perform(verifyRequest(challengeFrom(replayLogin),
                        currentSession(replayLogin, replayCsrf.sessionCookie()), replayCsrf, current, replayIp))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void mfaVerificationIsRateLimitedBySourceAddress() throws Exception {
        TestUser user = provisionUser(false);
        Enrollment enrollment = enroll(user);
        String loginIp = nextIp();
        CsrfMaterial csrf = obtainCsrf(loginIp);
        MvcResult login = performLogin(user, csrf, loginIp).andExpect(status().isAccepted()).andReturn();
        MfaChallengeResponse challenge = challengeFrom(login);
        Cookie session = currentSession(login, csrf.sessionCookie());
        String invalid = invalidCode(enrollment.secret());
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(verifyRequest(challenge, session, csrf, invalid, loginIp))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(verifyRequest(challenge, session, csrf, invalid, loginIp))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("MFA_RATE_LIMITED"));
    }

    @Test
    void pendingEnrollmentExpiresBeforeProofCanEnableIt() throws Exception {
        TestUser user = provisionUser(true);
        CsrfMaterial csrf = obtainCsrf(nextIp());
        MvcResult login = performLogin(user, csrf, nextIp()).andExpect(status().isAccepted()).andReturn();
        Cookie session = currentSession(login, csrf.sessionCookie());
        String enrollmentIp = nextIp();
        MfaEnrollmentStartResponse enrollment = startEnrollment(session, csrf, enrollmentIp);
        jdbcTemplate.update("UPDATE identity_mfa_factors SET pending_expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE user_id = ?",
                user.id());
        mockMvc.perform(post("/api/auth/mfa/enrollment/confirm")
                        .cookie(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new MfaEnrollmentConfirmRequest(currentCode(enrollment.secret()))))
                        .with(remoteAddress(enrollmentIp)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MFA_INVALID_ENROLLMENT_CODE"));
        assertEquals(MfaFactorStatus.PENDING,
                factorRepository.findByUserId(user.id()).orElseThrow().getStatus());
        assertEquals(0, countRecoveryCodes(user.id()));
    }

    private Enrollment enroll(TestUser user) throws Exception {
        String authIp = nextIp();
        CsrfMaterial csrf = obtainCsrf(authIp);
        MvcResult login = performLogin(user, csrf, authIp).andReturn();
        Cookie session = currentSession(login, csrf.sessionCookie());
        String enrollmentIp = nextIp();
        MfaEnrollmentStartResponse start = startEnrollment(session, csrf, enrollmentIp);
        MvcResult confirmed = confirmEnrollment(session, csrf, enrollmentIp, currentCode(start.secret()))
                .andExpect(status().isOk()).andReturn();
        MfaEnrollmentConfirmResponse result = objectMapper.readValue(
                confirmed.getResponse().getContentAsByteArray(), MfaEnrollmentConfirmResponse.class);
        assertTrue(result.enabled());
        return new Enrollment(user.id(), start.secret(), result.recoveryCodes());
    }

    private TestUser provisionUser(boolean requiredRole) {
        String password = randomPassword();
        var user = identityDirectory.provisionPendingUser(LOGIN_ID, password);
        identityDirectory.activateUser(user.getId());
        if (requiredRole) {
            var role = identityDirectory.createRole("REPORT_READER");
            var permission = permissionRepository.findByCode("identity:read")
                    .orElseGet(() -> identityDirectory.createPermission("identity:read"));
            identityDirectory.grantPermission(role.getId(), permission.getId());
            identityDirectory.assignRole(user.getId(), role.getId());
        }
        assertEquals(IdentityUserStatus.ACTIVE, identityDirectory.findUser(user.getId()).orElseThrow().getStatus());
        SecurityContextHolder.clearContext();
        return new TestUser(user.getId(), password);
    }

    private ResultActions performLogin(TestUser user, CsrfMaterial csrf, String ip) throws Exception {
        String body = objectMapper.writeValueAsString(new IdentityLoginRequest(LOGIN_ID, user.password()));
        return mockMvc.perform(post("/api/auth/login")
                        .cookie(csrf.sessionCookie())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(remoteAddress(ip)));
    }

    private MfaEnrollmentStartResponse startEnrollment(Cookie session, CsrfMaterial csrf, String ip)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/mfa/enrollment/start")
                        .cookie(session)
                        .header(csrf.headerName(), csrf.token())
                        .with(remoteAddress(ip)))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store"));
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), MfaEnrollmentStartResponse.class);
    }

    private org.springframework.test.web.servlet.ResultActions confirmEnrollment(
            Cookie session, CsrfMaterial csrf, String ip, String code) throws Exception {
        return mockMvc.perform(post("/api/auth/mfa/enrollment/confirm")
                .cookie(session)
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new MfaEnrollmentConfirmRequest(code)))
                .with(remoteAddress(ip)));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder verifyRequest(
            MfaChallengeResponse challenge, Cookie session, CsrfMaterial csrf, String code, String ip)
            throws Exception {
        return post("/api/auth/mfa/verify")
                .cookie(session)
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new MfaChallengeVerifyRequest(code, challenge.challengeId())))
                .with(remoteAddress(ip));
    }

    private CsrfMaterial obtainCsrf(String ip) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/auth/csrf").with(remoteAddress(ip)))
                .andExpect(status().isOk()).andReturn();
        CsrfTokenResponse csrf = objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), CsrfTokenResponse.class);
        return new CsrfMaterial(csrf.headerName(), csrf.token(), sessionCookie(result));
    }

    private MfaChallengeResponse challengeFrom(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), MfaChallengeResponse.class);
    }

    private Cookie currentSession(MvcResult result, Cookie fallback) {
        return result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(header -> header.startsWith("SESSION="))
                .map(header -> new Cookie("SESSION", header.substring("SESSION=".length()).split(";", 2)[0]))
                .findFirst().orElse(fallback);
    }

    private Cookie sessionCookie(MvcResult result) {
        return currentSession(result, null);
    }

    private RequestPostProcessor remoteAddress(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private String currentCode(String secret) {
        return new TOTPGenerator.Builder(secret).withClock(Clock.systemUTC()).build().now();
    }

    private String nextUnusedCode(UUID userId, String secret) {
        long lastAccepted = factorRepository.findByUserId(userId).orElseThrow().getLastAcceptedCounter();
        long currentCounter = Instant.now().getEpochSecond() / 30;
        long nextCounter = Math.max(currentCounter, lastAccepted + 1);
        return new TOTPGenerator.Builder(secret).withClock(Clock.systemUTC()).build().at(nextCounter * 30 + 1);
    }

    private String invalidCode(String secret) {
        TOTPGenerator generator = new TOTPGenerator.Builder(secret).withClock(Clock.systemUTC()).build();
        for (int i = 0; i < 1_000_000; i++) {
            String candidate = String.format("%06d", i);
            if (!generator.verify(candidate, 1)) {
                return candidate;
            }
        }
        throw new AssertionError("Could not find a non-matching TOTP test value");
    }

    private String expiredCode(String secret) {
        TOTPGenerator generator = new TOTPGenerator.Builder(secret).withClock(Clock.systemUTC()).build();
        Instant now = Instant.now();
        for (int seconds = 120; seconds < 900; seconds += 30) {
            String candidate = generator.at(now.minusSeconds(seconds));
            if (!generator.verify(candidate, 1)) {
                return candidate;
            }
        }
        throw new AssertionError("Could not find an expired TOTP test value");
    }

    private int countRecoveryCodes(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity_mfa_recovery_codes WHERE user_id = ?", Integer.class, userId);
    }

    private String hashRecoveryCode(String code) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }

    private String nextIp() {
        return "198.51.100." + IP_COUNTER.getAndIncrement();
    }

    private void cleanData() {
        jdbcTemplate.update("DELETE FROM SPRING_SESSION");
        jdbcTemplate.update("DELETE FROM identity_user_lifecycle_audit");
        jdbcTemplate.update("DELETE FROM identity_authorization_audit");
        userRepository.deleteAllInBatch();
        roleRepository.deleteAllInBatch();
        permissionRepository.deleteAllInBatch();
    }

    private static String randomPassword() {
        return UUID.randomUUID() + UUID.randomUUID().toString();
    }

    private static String randomBase64Key() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private record TestUser(UUID id, String password) {
    }

    private record Enrollment(UUID userId, String secret, List<String> recoveryCodes) {
    }

    private record CsrfMaterial(String headerName, String token, Cookie sessionCookie) {
    }
}
