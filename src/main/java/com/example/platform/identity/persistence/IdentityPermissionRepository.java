package com.example.platform.identity.persistence;

import java.util.UUID;
import java.util.Optional;

import com.example.platform.identity.domain.IdentityPermission;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityPermissionRepository extends JpaRepository<IdentityPermission, UUID> {
    Optional<IdentityPermission> findByCode(String code);
}
