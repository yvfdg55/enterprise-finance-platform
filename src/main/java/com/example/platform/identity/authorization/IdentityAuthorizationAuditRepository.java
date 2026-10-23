package com.example.platform.identity.authorization;

import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface IdentityAuthorizationAuditRepository extends Repository<IdentityAuthorizationAuditEntry, UUID> {
    IdentityAuthorizationAuditEntry save(IdentityAuthorizationAuditEntry entry);
}
