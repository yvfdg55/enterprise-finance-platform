package com.example.platform.identity.application;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.identity.domain.IdentityPermission;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.domain.IdentityLifecycleReason;
import com.example.platform.identity.authorization.IdentityAuthorizationAction;
import com.example.platform.identity.authorization.IdentityAuthorizationAuditService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityDirectoryService {

    private final IdentityUserRepository userRepository;
    private final IdentityRoleRepository roleRepository;
    private final IdentityPermissionRepository permissionRepository;
    private final PasswordEncoder passwordEncoder;
    private final IdentityAuthorizationAuditService auditService;
    private final IdentityLifecycleAuditService lifecycleAuditService;
    private final IdentitySessionInvalidationService sessionInvalidationService;

    public IdentityDirectoryService(
            IdentityUserRepository userRepository,
            IdentityRoleRepository roleRepository,
            IdentityPermissionRepository permissionRepository,
            PasswordEncoder passwordEncoder,
            IdentityAuthorizationAuditService auditService,
            IdentityLifecycleAuditService lifecycleAuditService,
            IdentitySessionInvalidationService sessionInvalidationService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.lifecycleAuditService = lifecycleAuditService;
        this.sessionInvalidationService = sessionInvalidationService;
    }

    @PreAuthorize("hasAuthority('identity:users:create')")
    @Transactional
    public IdentityUser createPendingUser() {
        IdentityUser user = userRepository.saveAndFlush(IdentityUser.pendingUser());
        auditService.record(IdentityAuthorizationAction.USER_CREATED, user.getId(), null, null);
        return user;
    }

    @PreAuthorize("hasAuthority('identity:users:create')")
    @Transactional
    public IdentityUser provisionPendingUser(String loginId, String rawPassword) {
        String normalizedLoginId = normalizeLoginId(loginId);
        if (rawPassword == null) {
            throw new IllegalArgumentException("Password is required");
        }
        int passwordBytes = rawPassword.getBytes(StandardCharsets.UTF_8).length;
        if (passwordBytes < 12 || passwordBytes > 72) {
            throw new IllegalArgumentException("Password must contain between 12 and 72 UTF-8 bytes");
        }
        String passwordHash = passwordEncoder.encode(rawPassword);
        IdentityUser user = userRepository.saveAndFlush(IdentityUser.pendingUser(normalizedLoginId, passwordHash));
        auditService.record(IdentityAuthorizationAction.USER_CREATED, user.getId(), null, null);
        return user;
    }

    @PreAuthorize("@identityAuthorizationPolicy.mayActivateUser(authentication, #p0)")
    @Transactional
    public void activateUser(UUID id) {
        transitionUserStatus(id, IdentityUserStatus.ACTIVE, IdentityLifecycleReason.ADMINISTRATIVE_REVIEW);
        auditService.record(IdentityAuthorizationAction.USER_ACTIVATED, id, null, null);
    }

    @PreAuthorize("@identityAuthorizationPolicy.mayChangeUserStatus(authentication, #p0)")
    @Transactional
    public void changeStatus(UUID id, IdentityUserStatus newStatus, IdentityLifecycleReason reason) {
        transitionUserStatus(id, newStatus, reason);
    }

    private void transitionUserStatus(
            UUID id,
            IdentityUserStatus newStatus,
            IdentityLifecycleReason reason) {
        IdentityUser user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new EntityNotFoundException("Identity user not found"));
        IdentityUserStatus previousStatus = user.getStatus();
        user.changeStatus(newStatus);
        userRepository.flush();
        lifecycleAuditService.record(id, previousStatus, newStatus, reason);
        if (newStatus == IdentityUserStatus.SUSPENDED || newStatus == IdentityUserStatus.CLOSED) {
            sessionInvalidationService.invalidateSessions(user.getLoginId());
        }
    }

    @PreAuthorize("hasAuthority('identity:read') and @privacyAuthorizationPolicy.mayAccess(authentication, 'IDENTITY_ACCOUNT')")
    @Transactional(readOnly = true)
    public Optional<IdentityUser> findUser(UUID id) {
        return userRepository.findWithRolesAndPermissionsById(id);
    }

    @PreAuthorize("hasAuthority('identity:roles:create')")
    @Transactional
    public IdentityRole createRole(String code) {
        IdentityRole role = roleRepository.saveAndFlush(new IdentityRole(code));
        auditService.record(IdentityAuthorizationAction.ROLE_CREATED, null, role.getId(), null);
        return role;
    }

    @PreAuthorize("hasAuthority('identity:permissions:create')")
    @Transactional
    public IdentityPermission createPermission(String code) {
        IdentityPermission permission = permissionRepository.saveAndFlush(new IdentityPermission(code));
        auditService.record(IdentityAuthorizationAction.PERMISSION_CREATED, null, null, permission.getId());
        return permission;
    }

    @PreAuthorize("@identityAuthorizationPolicy.mayAssignRole(authentication, #p0, #p1)")
    @Transactional
    public void assignRole(UUID userId, UUID roleId) {
        IdentityUser user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("Identity user not found"));
        IdentityRole role = roleRepository.findById(roleId)
                .orElseThrow(() -> new EntityNotFoundException("Identity role not found"));
        user.assignRole(role);
        userRepository.flush();
        auditService.record(IdentityAuthorizationAction.USER_ROLE_ASSIGNED, userId, roleId, null);
    }

    @PreAuthorize("@identityAuthorizationPolicy.mayGrantPermission(authentication, #p0, #p1)")
    @Transactional
    public void grantPermission(UUID roleId, UUID permissionId) {
        IdentityRole role = roleRepository.findById(roleId)
                .orElseThrow(() -> new EntityNotFoundException("Identity role not found"));
        IdentityPermission permission = permissionRepository.findById(permissionId)
                .orElseThrow(() -> new EntityNotFoundException("Identity permission not found"));
        role.grant(permission);
        roleRepository.flush();
        auditService.record(IdentityAuthorizationAction.ROLE_PERMISSION_GRANTED, null, roleId, permissionId);
    }

    public static String normalizeLoginId(String loginId) {
        if (loginId == null || loginId.isBlank()) {
            throw new IllegalArgumentException("Login identifier is required");
        }
        String normalized = loginId.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 128) {
            throw new IllegalArgumentException("Login identifier is too long");
        }
        return normalized;
    }
}
