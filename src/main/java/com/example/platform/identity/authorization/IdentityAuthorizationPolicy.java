package com.example.platform.identity.authorization;

import java.util.UUID;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("identityAuthorizationPolicy")
public class IdentityAuthorizationPolicy {

    private final IdentityUserRepository userRepository;
    private final IdentityRoleRepository roleRepository;
    private final IdentityPermissionRepository permissionRepository;

    public IdentityAuthorizationPolicy(
            IdentityUserRepository userRepository,
            IdentityRoleRepository roleRepository,
            IdentityPermissionRepository permissionRepository) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
    }

    public boolean mayActivateUser(Authentication authentication, UUID targetUserId) {
        return hasAuthority(authentication, "identity:users:activate")
                && isDifferentActor(authentication, targetUserId);
    }

    public boolean mayChangeUserStatus(Authentication authentication, UUID targetUserId) {
        return hasAuthority(authentication, "identity:users:status:manage")
                && isDifferentActor(authentication, targetUserId);
    }

    public boolean mayAssignRole(Authentication authentication, UUID targetUserId, UUID roleId) {
        if (!hasAuthority(authentication, "identity:roles:assign")
                || !isDifferentActor(authentication, targetUserId)
                || roleId == null) {
            return false;
        }
        return roleRepository.findWithPermissionsById(roleId)
                .map(role -> role.getPermissions().stream()
                        .allMatch(permission -> hasAuthority(authentication, permission.getCode())))
                .orElse(false);
    }

    public boolean mayGrantPermission(Authentication authentication, UUID roleId, UUID permissionId) {
        IdentityPrincipal principal = identityPrincipal(authentication);
        if (principal == null || !hasAuthority(authentication, "identity:permissions:assign")
                || roleId == null || permissionId == null
                || userRepository.existsByIdAndRoles_Id(principal.getUserId(), roleId)) {
            return false;
        }
        return permissionRepository.findById(permissionId)
                .map(permission -> hasAuthority(authentication, permission.getCode()))
                .orElse(false);
    }

    public boolean isDifferentActor(Authentication authentication, UUID otherActorUserId) {
        IdentityPrincipal principal = identityPrincipal(authentication);
        return principal != null && otherActorUserId != null
                && !principal.getUserId().equals(otherActorUserId);
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private IdentityPrincipal identityPrincipal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            return null;
        }
        return principal;
    }
}
