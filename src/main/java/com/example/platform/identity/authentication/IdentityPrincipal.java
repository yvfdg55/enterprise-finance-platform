package com.example.platform.identity.authentication;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import com.example.platform.identity.domain.IdentityUserStatus;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public final class IdentityPrincipal implements UserDetails, CredentialsContainer, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID userId;
    private final String loginId;
    private String passwordHash;
    private final Set<GrantedAuthority> authorities;
    private final IdentityUserStatus status;

    IdentityPrincipal(
            UUID userId,
            String loginId,
            String passwordHash,
            Set<GrantedAuthority> authorities,
            IdentityUserStatus status) {
        this.userId = userId;
        this.loginId = loginId;
        this.passwordHash = passwordHash;
        this.authorities = Set.copyOf(authorities);
        this.status = status;
    }

    public UUID getUserId() {
        return userId;
    }

    public IdentityPrincipal asMfaEnrollmentOnly() {
        return new IdentityPrincipal(userId, loginId, null,
                Set.of(new SimpleGrantedAuthority("MFA_ENROLLMENT")), status);
    }

    public boolean hasMfaEnrollmentOnlyAuthority() {
        return authorities.size() == 1 && authorities.contains(new SimpleGrantedAuthority("MFA_ENROLLMENT"));
    }

    @Override
    public String getUsername() {
        return loginId;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return status != IdentityUserStatus.SUSPENDED && status != IdentityUserStatus.CLOSED;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return status == IdentityUserStatus.ACTIVE;
    }

    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }
}
