package com.example.platform.ledger.application;

import java.util.UUID;

import com.example.platform.identity.authentication.IdentityPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

final class LedgerAuthorization {

    private LedgerAuthorization() {
    }

    static UUID require(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || authentication.getAuthorities().stream()
                        .noneMatch(granted -> authority.equals(granted.getAuthority()))) {
            throw new AccessDeniedException("The required ledger permission is missing");
        }
        return principal.getUserId();
    }
}
