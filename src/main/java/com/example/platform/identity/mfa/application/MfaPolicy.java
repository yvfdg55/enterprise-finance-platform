package com.example.platform.identity.mfa.application;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.platform.identity.authentication.IdentityPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MfaPolicy {
    private final boolean requireForAll;
    private final Set<String> requiredRoleAuthorities;

    public MfaPolicy(
            @Value("${identity.mfa.require-for-all:false}") boolean requireForAll,
            @Value("${identity.mfa.required-roles:}") String requiredRoles) {
        this.requireForAll = requireForAll;
        this.requiredRoleAuthorities = Arrays.stream(requiredRoles.split(","))
                .map(String::trim)
                .filter(role -> !role.isEmpty())
                .map(role -> role.toUpperCase(Locale.ROOT))
                .map(role -> role.startsWith("ROLE_") ? role : "ROLE_" + role)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isRequired(IdentityPrincipal principal) {
        if (requireForAll) {
            return true;
        }
        return principal.getAuthorities().stream()
                .anyMatch(authority -> requiredRoleAuthorities.contains(authority.getAuthority()));
    }
}
