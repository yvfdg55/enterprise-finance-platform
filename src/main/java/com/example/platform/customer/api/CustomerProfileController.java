package com.example.platform.customer.api;

import java.net.URI;
import java.util.UUID;

import com.example.platform.customer.application.CustomerProfileService;
import com.example.platform.customer.domain.CompanyCustomerDetails;
import com.example.platform.customer.domain.CustomerProfile;
import com.example.platform.customer.domain.IndividualCustomerDetails;
import com.example.platform.identity.authentication.IdentityPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customers")
public class CustomerProfileController {

    private final CustomerProfileService profileService;

    public CustomerProfileController(CustomerProfileService profileService) {
        this.profileService = profileService;
    }

    @PostMapping("/individuals")
    public ResponseEntity<CustomerProfileResponse> createIndividual(
            @AuthenticationPrincipal IdentityPrincipal principal,
            @Valid @RequestBody IndividualCustomerRequest request) {
        UUID identityUserId = principal == null ? null : principal.getUserId();
        CustomerProfile profile = profileService.createIndividual(
                identityUserId, request.givenName(), request.familyName());
        return ResponseEntity.created(URI.create("/api/customers/" + profile.getId()))
                .cacheControl(CacheControl.noStore())
                .body(toResponse(profile));
    }

    @PostMapping("/companies")
    public ResponseEntity<CustomerProfileResponse> createCompany(
            @AuthenticationPrincipal IdentityPrincipal principal,
            @Valid @RequestBody CompanyCustomerRequest request) {
        UUID identityUserId = principal == null ? null : principal.getUserId();
        CustomerProfile profile = profileService.createCompany(
                identityUserId, request.legalName(), request.displayName());
        return ResponseEntity.created(URI.create("/api/customers/" + profile.getId()))
                .cacheControl(CacheControl.noStore())
                .body(toResponse(profile));
    }

    @GetMapping("/{profileId}")
    public ResponseEntity<CustomerProfileResponse> findById(@PathVariable UUID profileId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(toResponse(profileService.findById(profileId)));
    }

    @PutMapping("/{profileId}/individual")
    public ResponseEntity<CustomerProfileResponse> updateIndividual(
            @PathVariable UUID profileId,
            @Valid @RequestBody IndividualCustomerRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(toResponse(
                profileService.updateIndividual(profileId, request.givenName(), request.familyName())));
    }

    @PutMapping("/{profileId}/company")
    public ResponseEntity<CustomerProfileResponse> updateCompany(
            @PathVariable UUID profileId,
            @Valid @RequestBody CompanyCustomerRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(toResponse(
                profileService.updateCompany(profileId, request.legalName(), request.displayName())));
    }

    private CustomerProfileResponse toResponse(CustomerProfile profile) {
        IndividualCustomerDetails individualDetails = profile.getIndividualDetails();
        CompanyCustomerDetails companyDetails = profile.getCompanyDetails();
        return new CustomerProfileResponse(
                profile.getId(),
                profile.getIdentityUser().getId(),
                profile.getType(),
                profile.getStatus(),
                profile.getCreatedAt(),
                profile.getUpdatedAt(),
                individualDetails == null ? null : new CustomerProfileResponse.IndividualDetails(
                        individualDetails.getGivenName(), individualDetails.getFamilyName()),
                companyDetails == null ? null : new CustomerProfileResponse.CompanyDetails(
                        companyDetails.getLegalName(), companyDetails.getDisplayName()));
    }
}
