package com.example.platform.identity.authentication;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityRole;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityUserDetailsService implements UserDetailsService {

    private static final String GENERIC_NOT_FOUND = "Invalid login identifier or password";

    private final IdentityUserRepository userRepository;

    public IdentityUserDetailsService(IdentityUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String loginId) throws UsernameNotFoundException {
        String normalizedLoginId;
        try {
            normalizedLoginId = IdentityDirectoryService.normalizeLoginId(loginId);
        } catch (IllegalArgumentException exception) {
            throw new UsernameNotFoundException(GENERIC_NOT_FOUND);
        }

        IdentityUser user = userRepository.findWithRolesAndPermissionsByLoginId(normalizedLoginId)
                .filter(candidate -> candidate.getPasswordHash() != null)
                .orElseThrow(() -> new UsernameNotFoundException(GENERIC_NOT_FOUND));

        return toPrincipal(user);
    }

    @Transactional(readOnly = true)
    public IdentityPrincipal loadPrincipalById(UUID userId) {
        IdentityUser user = userRepository.findWithRolesAndPermissionsById(userId)
                .filter(candidate -> candidate.getPasswordHash() != null)
                .orElseThrow(() -> new UsernameNotFoundException(GENERIC_NOT_FOUND));
        return toPrincipal(user);
    }

    private IdentityPrincipal toPrincipal(IdentityUser user) {
        Set<GrantedAuthority> authorities = new HashSet<>();
        for (IdentityRole role : user.getRoles()) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role.getCode()));
            role.getPermissions().stream()
                    .map(permission -> new SimpleGrantedAuthority(permission.getCode()))
                    .forEach(authorities::add);
        }
        return new IdentityPrincipal(
                user.getId(),
                user.getLoginId(),
                user.getPasswordHash(),
                authorities,
                user.getStatus());
    }
}
