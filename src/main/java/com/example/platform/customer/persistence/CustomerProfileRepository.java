package com.example.platform.customer.persistence;

import java.util.Optional;
import java.util.UUID;

import com.example.platform.customer.application.CustomerAccountHolderEligibility;
import com.example.platform.customer.domain.CustomerProfile;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerProfileRepository extends JpaRepository<CustomerProfile, UUID> {

    boolean existsByIdentityUser_Id(UUID identityUserId);

    boolean existsByIdAndIdentityUser_Id(UUID profileId, UUID identityUserId);

    @EntityGraph(attributePaths = {"identityUser", "individualDetails", "companyDetails"})
    @Query("select profile from CustomerProfile profile where profile.id = :id")
    Optional<CustomerProfile> findWithDetailsById(@Param("id") UUID id);

    @Query("select new com.example.platform.customer.application.CustomerAccountHolderEligibility("
            + "profile.id, profile.identityUser.id, profile.type, profile.status, profile.identityUser.status) "
            + "from CustomerProfile profile where profile.id = :id")
    Optional<CustomerAccountHolderEligibility> findAccountOpeningEligibility(@Param("id") UUID id);
}
