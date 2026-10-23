package com.example.platform.identity.persistence;

import java.util.UUID;
import java.util.Optional;

import com.example.platform.identity.domain.IdentityRole;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityRoleRepository extends JpaRepository<IdentityRole, UUID> {
    @EntityGraph(attributePaths = "permissions")
    Optional<IdentityRole> findWithPermissionsById(UUID id);
}
