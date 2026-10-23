package com.example.platform.customer.domain;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.identity.domain.IdentityUser;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

@Entity
@Table(name = "customer_profiles")
public class CustomerProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "identity_user_id", nullable = false, unique = true, updatable = false)
    private IdentityUser identityUser;

    @Enumerated(EnumType.STRING)
    @Column(name = "customer_type", nullable = false, length = 16, updatable = false)
    private CustomerType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "profile_status", nullable = false, length = 16)
    private CustomerProfileStatus status = CustomerProfileStatus.DRAFT;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToOne(mappedBy = "profile", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private IndividualCustomerDetails individualDetails;

    @OneToOne(mappedBy = "profile", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private CompanyCustomerDetails companyDetails;

    protected CustomerProfile() {
    }

    private CustomerProfile(IdentityUser identityUser, CustomerType type) {
        this.identityUser = identityUser;
        this.type = type;
    }

    public static CustomerProfile individual(IdentityUser identityUser, String givenName, String familyName) {
        CustomerProfile profile = new CustomerProfile(identityUser, CustomerType.INDIVIDUAL);
        profile.individualDetails = new IndividualCustomerDetails(profile, givenName, familyName);
        return profile;
    }

    public static CustomerProfile company(IdentityUser identityUser, String legalName, String displayName) {
        CustomerProfile profile = new CustomerProfile(identityUser, CustomerType.COMPANY);
        profile.companyDetails = new CompanyCustomerDetails(profile, legalName, displayName);
        return profile;
    }

    @PrePersist
    void beforeInsert() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void beforeUpdate() {
        updatedAt = Instant.now();
    }

    public void updateIndividualDetails(String givenName, String familyName) {
        if (type != CustomerType.INDIVIDUAL || individualDetails == null) {
            throw new CustomerProfileTypeMismatchException();
        }
        individualDetails.update(givenName, familyName);
        updatedAt = Instant.now();
    }

    public void updateCompanyDetails(String legalName, String displayName) {
        if (type != CustomerType.COMPANY || companyDetails == null) {
            throw new CustomerProfileTypeMismatchException();
        }
        companyDetails.update(legalName, displayName);
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public IdentityUser getIdentityUser() {
        return identityUser;
    }

    public CustomerType getType() {
        return type;
    }

    public CustomerProfileStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public IndividualCustomerDetails getIndividualDetails() {
        return individualDetails;
    }

    public CompanyCustomerDetails getCompanyDetails() {
        return companyDetails;
    }
}
