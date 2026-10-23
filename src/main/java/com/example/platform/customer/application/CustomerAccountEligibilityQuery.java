package com.example.platform.customer.application;

import java.util.Optional;
import java.util.UUID;

import com.example.platform.customer.persistence.CustomerProfileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal module query; deliberately returns no names or customer-document data. */
@Service
public class CustomerAccountEligibilityQuery {

    private final CustomerProfileRepository profiles;

    public CustomerAccountEligibilityQuery(CustomerProfileRepository profiles) {
        this.profiles = profiles;
    }

    @Transactional(readOnly = true)
    public Optional<CustomerAccountHolderEligibility> findHolder(UUID profileId) {
        return profiles.findAccountOpeningEligibility(profileId);
    }
}
