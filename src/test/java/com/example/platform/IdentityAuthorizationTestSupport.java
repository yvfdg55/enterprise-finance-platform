package com.example.platform;

import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.domain.IdentityPermission;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

final class IdentityAuthorizationTestSupport {

    static final Set<String> ADMIN_AUTHORITIES = Set.of(
            "identity:read",
            "identity:users:create",
            "identity:users:activate",
            "identity:users:status:manage",
            "identity:roles:create",
            "identity:roles:assign",
            "identity:permissions:create",
            "identity:permissions:assign");

    private IdentityAuthorizationTestSupport() {
    }

    static UUID installActor(
            IdentityUserRepository userRepository,
            IdentityRoleRepository roleRepository,
            IdentityPermissionRepository permissionRepository,
            IdentityUserDetailsService userDetailsService,
            Set<String> authorities) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        var permissions = authorities.stream()
                .map(code -> permissionRepository.findByCode(code)
                        .orElseGet(() -> permissionRepository.saveAndFlush(new IdentityPermission(code))))
                .toList();

        IdentityRole role = roleRepository.saveAndFlush(new IdentityRole("TEST_ACTOR_" + suffix));
        permissions.forEach(role::grant);
        roleRepository.saveAndFlush(role);

        String testOnlyHash = new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        IdentityUser actor = IdentityUser.pendingUser("test-actor-" + suffix, testOnlyHash);
        actor.changeStatus(IdentityUserStatus.ACTIVE);
        actor.assignRole(role);
        actor = userRepository.saveAndFlush(actor);

        var principal = userDetailsService.loadPrincipalById(actor.getId());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        return actor.getId();
    }

}
