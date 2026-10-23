package com.example.platform.customer.authorization;

import java.util.UUID;

import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("customerAuthorizationPolicy")
public class CustomerAuthorizationPolicy {

    private final CustomerProfileRepository profileRepository;

    public CustomerAuthorizationPolicy(CustomerProfileRepository profileRepository) {
        this.profileRepository = profileRepository;
    }

    public boolean mayCreate(Authentication authentication, UUID identityUserId) {
        IdentityPrincipal principal = principal(authentication);
        return principal != null
                && identityUserId != null
                && principal.getUserId().equals(identityUserId)
                && hasAuthority(authentication, "customer:create:own");
    }

    public boolean mayRead(Authentication authentication, UUID profileId) {
        IdentityPrincipal principal = principal(authentication);
        if (principal == null || profileId == null) {
            return false;
        }
        if (hasAuthority(authentication, "customer:read:any")) {
            return true;
        }
        return hasAuthority(authentication, "customer:read:own")
                && profileRepository.existsByIdAndIdentityUser_Id(profileId, principal.getUserId());
    }

    public boolean mayUpdate(Authentication authentication, UUID profileId) {
        IdentityPrincipal principal = principal(authentication);
        if (principal == null || profileId == null) {
            return false;
        }
        if (hasAuthority(authentication, "customer:update:any")) {
            return true;
        }
        return hasAuthority(authentication, "customer:update:own")
                && profileRepository.existsByIdAndIdentityUser_Id(profileId, principal.getUserId());
    }

    private IdentityPrincipal principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal identityPrincipal)) {
            return null;
        }
        return identityPrincipal;
    }

    private boolean hasAuthority(Authentication authentication, String required) {
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(authority -> required.equals(authority.getAuthority()));
    }
}
