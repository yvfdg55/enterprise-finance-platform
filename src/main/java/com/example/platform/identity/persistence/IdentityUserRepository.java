package com.example.platform.identity.persistence;

import java.util.Optional;
import java.util.UUID;

import com.example.platform.identity.domain.IdentityUser;
import com.example.platform.identity.domain.IdentityUserStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface IdentityUserRepository extends JpaRepository<IdentityUser, UUID> {

    @EntityGraph(attributePaths = {"roles", "roles.permissions"})
    Optional<IdentityUser> findWithRolesAndPermissionsById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from IdentityUser user where user.id = :id")
    Optional<IdentityUser> findByIdForUpdate(@Param("id") UUID id);

    @EntityGraph(attributePaths = {"roles", "roles.permissions"})
    Optional<IdentityUser> findWithRolesAndPermissionsByLoginId(String loginId);

    boolean existsByIdAndRoles_Id(UUID userId, UUID roleId);

    boolean existsByIdAndStatus(UUID userId, IdentityUserStatus status);
}
