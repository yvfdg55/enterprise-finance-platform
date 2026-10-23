package com.example.platform.audit.application;

import java.time.Duration;
import java.util.regex.Pattern;

import com.example.platform.audit.domain.AuditQueryException;
import com.example.platform.audit.domain.AuditSearchCriteria;
import com.example.platform.audit.domain.AuditSearchPage;
import com.example.platform.audit.persistence.AuditEventRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditQueryService {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,95}");
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final long MAX_RANGE_DAYS = 366;
    private final AuditEventRepository repository;
    private final PrivacyAuthorizationPolicy privacy;

    public AuditQueryService(AuditEventRepository repository, PrivacyAuthorizationPolicy privacy) {
        this.repository = repository;
        this.privacy = privacy;
    }

    @PreAuthorize("hasAuthority('audit:events:read') and @privacyAuthorizationPolicy.mayAccess(authentication, 'AUDIT_EVENT')")
    @Transactional(readOnly = true)
    public AuditSearchPage search(AuditSearchCriteria criteria) {
        validate(criteria);
        return new AuditSearchPage(repository.search(criteria), repository.count(criteria),
                criteria.page(), criteria.size());
    }

    private void validate(AuditSearchCriteria criteria) {
        if (criteria.page() < 0 || criteria.page() > 100_000 || criteria.size() < 1 || criteria.size() > 100) {
            throw new AuditQueryException();
        }
        if ((criteria.from() == null) != (criteria.to() == null)) {
            throw new AuditQueryException();
        }
        if (criteria.from() != null && (!criteria.from().isBefore(criteria.to())
                || Duration.between(criteria.from(), criteria.to()).toDays() > MAX_RANGE_DAYS)) {
            throw new AuditQueryException();
        }
        if (criteria.eventType() != null && !CODE.matcher(criteria.eventType()).matches()) {
            throw new AuditQueryException();
        }
        if (criteria.correlationId() != null && !SAFE_ID.matcher(criteria.correlationId()).matches()) {
            throw new AuditQueryException();
        }
        if (criteria.requestId() != null && !SAFE_ID.matcher(criteria.requestId()).matches()) {
            throw new AuditQueryException();
        }
        if (criteria.eventType() == null && criteria.actorUserId() == null && criteria.from() == null
                && criteria.correlationId() == null && criteria.requestId() == null) {
            throw new AuditQueryException();
        }
    }
}
