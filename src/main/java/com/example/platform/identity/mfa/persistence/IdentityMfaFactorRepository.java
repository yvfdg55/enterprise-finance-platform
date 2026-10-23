package com.example.platform.identity.mfa.persistence;

import java.util.Optional;
import java.util.UUID;

import com.example.platform.identity.mfa.domain.IdentityMfaFactor;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityMfaFactorRepository extends JpaRepository<IdentityMfaFactor, UUID> {
    Optional<IdentityMfaFactor> findByUserId(UUID userId);
}
