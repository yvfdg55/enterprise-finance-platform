package com.example.platform.identity.api;

import java.util.UUID;

import com.example.platform.identity.authentication.LoginAttemptLimiter;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.mfa.application.MfaEnrollmentService;
import com.example.platform.identity.mfa.application.MfaInvalidChallengeException;
import com.example.platform.identity.mfa.application.MfaInvalidEnrollmentCodeException;
import com.example.platform.identity.mfa.application.MfaLoginChallengeService;
import com.example.platform.identity.mfa.application.MfaRateLimitExceededException;
import com.example.platform.identity.mfa.application.MfaSecurityAuditLogger;
import com.example.platform.identity.mfa.application.MfaSecurityAuditLogger.Event;
import com.example.platform.identity.mfa.application.MfaVerificationMethod;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/mfa")
public class IdentityMfaController {
    private final MfaEnrollmentService enrollmentService;
    private final MfaLoginChallengeService challengeService;
    private final IdentityUserDetailsService userDetailsService;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final LoginAttemptLimiter attemptLimiter;
    private final MfaSecurityAuditLogger auditLogger;

    public IdentityMfaController(
            MfaEnrollmentService enrollmentService,
            MfaLoginChallengeService challengeService,
            IdentityUserDetailsService userDetailsService,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            SecurityContextRepository securityContextRepository,
            LoginAttemptLimiter attemptLimiter,
            MfaSecurityAuditLogger auditLogger) {
        this.enrollmentService = enrollmentService;
        this.challengeService = challengeService;
        this.userDetailsService = userDetailsService;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.attemptLimiter = attemptLimiter;
        this.auditLogger = auditLogger;
    }

    @PostMapping("/verify")
    public ResponseEntity<IdentityLoginResponse> verifyLoginChallenge(
            @Valid @RequestBody MfaChallengeVerifyRequest verifyRequest,
            HttpServletRequest request,
            HttpServletResponse response) {
        enforceRateLimit(request);
        UUID userId = challengeService.validate(verifyRequest.challengeId(), request);
        MfaVerificationMethod method = enrollmentService.verifyEnabledFactor(userId, verifyRequest.code());
        if (method == MfaVerificationMethod.NONE) {
            auditLogger.record(Event.LOGIN_CHALLENGE_REJECTED, userId);
            throw new MfaInvalidChallengeException();
        }
        IdentityPrincipal principal;
        try {
            principal = userDetailsService.loadPrincipalById(userId);
        } catch (org.springframework.security.core.userdetails.UsernameNotFoundException exception) {
            challengeService.consume(request);
            throw new MfaInvalidChallengeException();
        }
        if (!principal.isEnabled() || !principal.isAccountNonLocked()) {
            challengeService.consume(request);
            throw new MfaInvalidChallengeException();
        }
        principal.eraseCredentials();
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities());
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        challengeService.consume(request);
        saveAuthentication(authentication, request, response);
        if (method == MfaVerificationMethod.RECOVERY_CODE) {
            auditLogger.record(Event.RECOVERY_CODE_USED, userId);
        }
        auditLogger.record(Event.LOGIN_MFA_SUCCEEDED, userId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new IdentityLoginResponse(userId));
    }

    @PostMapping("/enrollment/start")
    public ResponseEntity<MfaEnrollmentStartResponse> startEnrollment(
            HttpServletRequest request) {
        enforceRateLimit(request);
        IdentityPrincipal principal = currentPrincipal();
        MfaEnrollmentService.EnrollmentStarted started = enrollmentService.startEnrollment(
                principal.getUserId(), principal.getUsername());
        auditLogger.record(Event.ENROLLMENT_STARTED, principal.getUserId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new MfaEnrollmentStartResponse(started.secret(), started.otpauthUri(), started.expiresAt()));
    }

    @PostMapping("/enrollment/confirm")
    public ResponseEntity<MfaEnrollmentConfirmResponse> confirmEnrollment(
            @Valid @RequestBody MfaEnrollmentConfirmRequest confirmRequest,
            HttpServletRequest request,
            HttpServletResponse response) {
        enforceRateLimit(request);
        IdentityPrincipal current = currentPrincipal();
        var recoveryCodes = enrollmentService.confirmEnrollment(current.getUserId(), confirmRequest.code());
        auditLogger.record(Event.MFA_ENABLED, current.getUserId());
        if (current.hasMfaEnrollmentOnlyAuthority()) {
            IdentityPrincipal fullPrincipal;
            try {
                fullPrincipal = userDetailsService.loadPrincipalById(current.getUserId());
            } catch (org.springframework.security.core.userdetails.UsernameNotFoundException exception) {
                throw new MfaInvalidEnrollmentCodeException();
            }
            if (!fullPrincipal.isEnabled() || !fullPrincipal.isAccountNonLocked()) {
                throw new MfaInvalidEnrollmentCodeException();
            }
            fullPrincipal.eraseCredentials();
            Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                    fullPrincipal, null, fullPrincipal.getAuthorities());
            sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
            saveAuthentication(authentication, request, response);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new MfaEnrollmentConfirmResponse(true, recoveryCodes));
    }

    private void enforceRateLimit(HttpServletRequest request) {
        if (!attemptLimiter.tryAcquire("mfa:" + request.getRemoteAddr())) {
            auditLogger.record(Event.RATE_LIMITED, null);
            throw new MfaRateLimitExceededException();
        }
    }

    private IdentityPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new MfaInvalidChallengeException();
        }
        return principal;
    }

    private void saveAuthentication(Authentication authentication,
                                    HttpServletRequest request,
                                    HttpServletResponse response) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }
}
