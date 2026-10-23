package com.example.platform.privacy.authorization;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.domain.PrivacyDataCategory;
import com.example.platform.privacy.persistence.PrivacyRepository;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component("privacyAuthorizationPolicy")
public class PrivacyAuthorizationPolicy {

    private final PrivacyRepository repository;

    public PrivacyAuthorizationPolicy(PrivacyRepository repository) {
        this.repository = repository;
    }

    public boolean mayAccess(Authentication authentication, String categoryCode) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal)) {
            return false;
        }
        PrivacyDataCategory category = repository.findCategory(categoryCode).orElse(null);
        return mayAccess(authentication, category);
    }

    public List<String> accessibleCategoryCodes(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal)) {
            return List.of();
        }
        return repository.listCategories().stream()
                .filter(category -> mayAccess(authentication, category))
                .map(PrivacyDataCategory::categoryCode)
                .toList();
    }

    private boolean mayAccess(Authentication authentication, PrivacyDataCategory category) {
        if (category == null || !category.active()) {
            return false;
        }
        if (category.classification().permissionSuffix().equals("public")) {
            return true;
        }
        String required = "privacy:data:access:" + category.classification().permissionSuffix();
        return authentication.getAuthorities().stream()
                .anyMatch(granted -> required.equals(granted.getAuthority()));
    }
}
