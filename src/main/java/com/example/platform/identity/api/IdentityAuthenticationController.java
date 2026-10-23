package com.example.platform.identity.api;

import com.example.platform.identity.authentication.IdentityAuthenticationService;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.LoginAttemptLimiter;
import com.example.platform.identity.authentication.LoginRateLimitExceededException;
import com.example.platform.identity.mfa.application.MfaEnrollmentService;
import com.example.platform.identity.mfa.application.MfaEncryptionUnavailableException;
import com.example.platform.identity.mfa.application.MfaKeyRing;
import com.example.platform.identity.mfa.application.MfaLoginChallengeService;
import com.example.platform.identity.mfa.application.MfaPolicy;
import com.example.platform.identity.mfa.application.MfaSecurityAuditLogger;
import com.example.platform.identity.mfa.application.MfaSecurityAuditLogger.Event;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class IdentityAuthenticationController {
    private final IdentityAuthenticationService authenticationService;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final MfaEnrollmentService mfaEnrollmentService;
    private final MfaPolicy mfaPolicy;
    private final MfaLoginChallengeService challengeService;
    private final MfaKeyRing keyRing;
    private final MfaSecurityAuditLogger auditLogger;
    private final MessageSource messageSource;
    private final SecurityContextLogoutHandler logoutHandler = new SecurityContextLogoutHandler();

    public IdentityAuthenticationController(
            IdentityAuthenticationService authenticationService,
            LoginAttemptLimiter loginAttemptLimiter,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            SecurityContextRepository securityContextRepository,
            MfaEnrollmentService mfaEnrollmentService,
            MfaPolicy mfaPolicy,
            MfaLoginChallengeService challengeService,
            MfaKeyRing keyRing,
            MfaSecurityAuditLogger auditLogger,
            MessageSource messageSource) {
        this.authenticationService = authenticationService;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.mfaEnrollmentService = mfaEnrollmentService;
        this.mfaPolicy = mfaPolicy;
        this.challengeService = challengeService;
        this.keyRing = keyRing;
        this.auditLogger = auditLogger;
        this.messageSource = messageSource;
    }

    @GetMapping("/csrf")
    public ResponseEntity<CsrfTokenResponse> csrfToken(@RequestAttribute("_csrf") CsrfToken csrfToken) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CsrfTokenResponse(csrfToken.getHeaderName(), csrfToken.getToken()));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody IdentityLoginRequest loginRequest,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (!loginAttemptLimiter.tryAcquire("login:" + request.getRemoteAddr())) {
            auditLogger.record(Event.LOGIN_RATE_LIMITED, null);
            throw new LoginRateLimitExceededException();
        }
        Authentication authentication;
        try {
            authentication = authenticationService.authenticate(loginRequest.loginId(), loginRequest.password());
        } catch (AuthenticationException exception) {
            auditLogger.record(Event.LOGIN_FAILED, null);
            throw exception;
        }
        IdentityPrincipal principal = (IdentityPrincipal) authentication.getPrincipal();
        boolean factorEnabled = mfaEnrollmentService.hasEnabledFactor(principal.getUserId());

        if (factorEnabled) {
            sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
            SecurityContext emptyContext = SecurityContextHolder.createEmptyContext();
            SecurityContextHolder.setContext(emptyContext);
            securityContextRepository.saveContext(emptyContext, request, response);
            MfaLoginChallengeService.IssuedChallenge challenge = challengeService.issue(principal.getUserId(), request);
            auditLogger.record(Event.LOGIN_CHALLENGE_ISSUED, principal.getUserId());
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .body(new MfaChallengeResponse(challenge.challengeId(), challenge.expiresAt()));
        }

        if (mfaPolicy.isRequired(principal)) {
            auditLogger.record(Event.MFA_ENROLLMENT_REQUIRED, principal.getUserId());
            if (!keyRing.isAvailable()) {
                throw new MfaEncryptionUnavailableException();
            }
            IdentityPrincipal enrollmentPrincipal = principal.asMfaEnrollmentOnly();
            Authentication restrictedAuthentication = UsernamePasswordAuthenticationToken.authenticated(
                    enrollmentPrincipal, null, enrollmentPrincipal.getAuthorities());
            saveAuthentication(restrictedAuthentication, request, response);
            String message = messageSource.getMessage(
                    "error.mfa.enrollment_required", null, LocaleContextHolder.getLocale());
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .body(new MfaEnrollmentRequiredResponse("MFA_ENROLLMENT_REQUIRED", message));
        }

        saveAuthentication(authentication, request, response);
        auditLogger.record(Event.LOGIN_SUCCEEDED, principal.getUserId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new IdentityLoginResponse(principal.getUserId()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        java.util.UUID actorId = authentication != null
                && authentication.getPrincipal() instanceof IdentityPrincipal principal
                ? principal.getUserId() : null;
        auditLogger.record(Event.LOGOUT_SUCCEEDED, actorId);
        logoutHandler.logout(request, response, authentication);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private void saveAuthentication(Authentication authentication, HttpServletRequest request,
                                    HttpServletResponse response) {
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }
}
