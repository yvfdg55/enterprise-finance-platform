package com.example.platform.customer.application;

import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.domain.CustomerProfileAlreadyExistsException;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityUserRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerProfileService {

    private final CustomerProfileRepository profileRepository;
    private final IdentityUserRepository identityUserRepository;
    private final AuditEventService auditEvents;

    public CustomerProfileService(
            CustomerProfileRepository profileRepository,
            IdentityUserRepository identityUserRepository,
            AuditEventService auditEvents) {
        this.profileRepository = profileRepository;
        this.identityUserRepository = identityUserRepository;
        this.auditEvents = auditEvents;
    }

    @PreAuthorize("@customerAuthorizationPolicy.mayCreate(authentication, #p0)")
    @Transactional
    public CustomerProfile createIndividual(UUID identityUserId, String givenName, String familyName) {
        IdentityUser identityUser = requireActiveIdentityUser(identityUserId);
        ensureNoExistingProfile(identityUserId);
        CustomerProfile profile = profileRepository.saveAndFlush(
                CustomerProfile.individual(identityUser, givenName.trim(), familyName.trim()));
        recordChange("CUSTOMER.PROFILE_CREATED", identityUserId, profile.getId(), "INDIVIDUAL");
        return profile;
    }

    @PreAuthorize("@customerAuthorizationPolicy.mayCreate(authentication, #p0)")
    @Transactional
    public CustomerProfile createCompany(UUID identityUserId, String legalName, String displayName) {
        IdentityUser identityUser = requireActiveIdentityUser(identityUserId);
        ensureNoExistingProfile(identityUserId);
        String normalizedDisplayName = displayName == null || displayName.isBlank() ? null : displayName.trim();
        CustomerProfile profile = profileRepository.saveAndFlush(
                CustomerProfile.company(identityUser, legalName.trim(), normalizedDisplayName));
        recordChange("CUSTOMER.PROFILE_CREATED", identityUserId, profile.getId(), "COMPANY");
        return profile;
    }

    @PreAuthorize("@customerAuthorizationPolicy.mayRead(authentication, #p0)")
    @Transactional(readOnly = true)
    public CustomerProfile findById(UUID profileId) {
        IdentityPrincipal principal = requireActiveCurrentUser();
        CustomerProfile profile = profileRepository.findWithDetailsById(profileId)
                .orElseThrow(() -> new EntityNotFoundException("Customer profile not found"));
        auditEvents.recordStandalone(AuditEventDraft.user(principal.getUserId(),
                "CUSTOMER.PROFILE_READ", "CUSTOMER", profileId,
                "CUSTOMER_PROFILE", profileId, null, null, null,
                AuditOutcome.SUCCESS, null, null));
        return profile;
    }

    @PreAuthorize("@customerAuthorizationPolicy.mayUpdate(authentication, #p0)")
    @Transactional
    public CustomerProfile updateIndividual(UUID profileId, String givenName, String familyName) {
        IdentityPrincipal principal = requireActiveCurrentUser();
        CustomerProfile profile = findProfileForUpdate(profileId);
        profile.updateIndividualDetails(givenName.trim(), familyName.trim());
        CustomerProfile saved = profileRepository.saveAndFlush(profile);
        recordChange("CUSTOMER.PROFILE_UPDATED", principal.getUserId(), profileId, "INDIVIDUAL");
        return saved;
    }

    @PreAuthorize("@customerAuthorizationPolicy.mayUpdate(authentication, #p0)")
    @Transactional
    public CustomerProfile updateCompany(UUID profileId, String legalName, String displayName) {
        IdentityPrincipal principal = requireActiveCurrentUser();
        CustomerProfile profile = findProfileForUpdate(profileId);
        String normalizedDisplayName = displayName == null || displayName.isBlank() ? null : displayName.trim();
        profile.updateCompanyDetails(legalName.trim(), normalizedDisplayName);
        CustomerProfile saved = profileRepository.saveAndFlush(profile);
        recordChange("CUSTOMER.PROFILE_UPDATED", principal.getUserId(), profileId, "COMPANY");
        return saved;
    }

    private void recordChange(String eventType, UUID actorId, UUID profileId, String customerType) {
        auditEvents.record(AuditEventDraft.user(actorId, eventType, "CUSTOMER", profileId,
                "CUSTOMER_PROFILE", profileId, actorId, null, customerType,
                AuditOutcome.SUCCESS, null, customerType));
    }

    private CustomerProfile findProfileForUpdate(UUID profileId) {
        return profileRepository.findWithDetailsById(profileId)
                .orElseThrow(() -> new EntityNotFoundException("Customer profile not found"));
    }

    private void ensureNoExistingProfile(UUID identityUserId) {
        if (profileRepository.existsByIdentityUser_Id(identityUserId)) {
            throw new CustomerProfileAlreadyExistsException();
        }
    }

    private IdentityUser requireActiveIdentityUser(UUID identityUserId) {
        IdentityPrincipal principal = currentIdentityPrincipal();
        if (!principal.getUserId().equals(identityUserId)) {
            throw new AccessDeniedException("Customer profiles can only be created for the authenticated account");
        }
        return identityUserRepository.findById(identityUserId)
                .filter(user -> user.getStatus() == IdentityUserStatus.ACTIVE)
                .orElseThrow(() -> new AccessDeniedException("An active identity account is required"));
    }

    private IdentityPrincipal requireActiveCurrentUser() {
        IdentityPrincipal principal = currentIdentityPrincipal();
        identityUserRepository.findById(principal.getUserId())
                .filter(user -> user.getStatus() == IdentityUserStatus.ACTIVE)
                .orElseThrow(() -> new AccessDeniedException("An active identity account is required"));
        return principal;
    }

    private IdentityPrincipal currentIdentityPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity account is required");
        }
        return principal;
    }
}
