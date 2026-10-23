package com.example.platform.customer.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "company_customer_details")
public class CompanyCustomerDetails {

    @Id
    @Column(name = "customer_profile_id", nullable = false, updatable = false)
    private UUID id;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_profile_id", nullable = false, updatable = false)
    private CustomerProfile profile;

    @Column(name = "legal_name", nullable = false, length = 200)
    private String legalName;

    @Column(name = "display_name", length = 200)
    private String displayName;

    protected CompanyCustomerDetails() {
    }

    CompanyCustomerDetails(CustomerProfile profile, String legalName, String displayName) {
        this.profile = profile;
        this.legalName = legalName;
        this.displayName = displayName;
    }

    void update(String legalName, String displayName) {
        this.legalName = legalName;
        this.displayName = displayName;
    }

    public String getLegalName() {
        return legalName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
