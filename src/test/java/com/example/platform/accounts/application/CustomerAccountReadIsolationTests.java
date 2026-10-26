package com.example.platform.identity.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.application.CustomerAccountBalanceHoldQuery;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.accounts.product.persistence.AccountProductRepository;
import com.example.platform.branch.persistence.BankBranchRepository;
import com.example.platform.customer.application.CustomerAccountEligibilityQuery;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.fee.persistence.FeeRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.kyc.application.KycAccountEligibilityQuery;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.application.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class CustomerAccountReadIsolationTests {
    @Mock CustomerAccountRepository accounts;
    @Mock BankBranchRepository branches;
    @Mock AccountProductRepository products;
    @Mock CustomerAccountBalanceHoldQuery balanceHolds;
    @Mock CustomerAccountEligibilityQuery customerEligibility;
    @Mock KycAccountEligibilityQuery kyc;
    @Mock WorkflowService workflows;
    @Mock PrivacyAuthorizationPolicy privacy;
    @Mock LedgerAccountPostingQueryService ledger;
    @Mock AuditEventService audit;
    @Mock InterestRateRepository interestRates;
    @Mock FeeRepository fees;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ownReaderOnlyQueriesAccountsOwnedByCurrentIdentity() {
        UUID userId = UUID.randomUUID();
        authenticate(userId, "accounts:read:own");
        when(privacy.mayAccess(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("CUSTOMER_ACCOUNT")))
                .thenReturn(true);
        List<CustomerAccountRecord> expected = List.of();
        when(accounts.findAccountsForOwner(userId)).thenReturn(expected);

        var service = service();
        assertEquals(expected, service.listAccessible());
        verify(accounts).findAccountsForOwner(userId);
        verify(accounts, never()).findAllAccounts();
    }

    @Test
    void anyReaderUsesAllAccountsQuery() {
        UUID userId = UUID.randomUUID();
        authenticate(userId, "accounts:read:any");
        when(privacy.mayAccess(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("CUSTOMER_ACCOUNT")))
                .thenReturn(true);
        List<CustomerAccountRecord> expected = List.of();
        when(accounts.findAllAccounts()).thenReturn(expected);

        assertEquals(expected, service().listAccessible());
        verify(accounts).findAllAccounts();
        verify(accounts, never()).findAccountsForOwner(userId);
    }

    @Test
    void identityWithoutReadAuthorityIsRejected() {
        authenticate(UUID.randomUUID(), "transaction:transfers:read:own");
        when(privacy.mayAccess(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("CUSTOMER_ACCOUNT")))
                .thenReturn(true);

        assertThrows(AccessDeniedException.class, () -> service().listAccessible());
        verify(accounts, never()).findAllAccounts();
        verify(accounts, never()).findAccountsForOwner(org.mockito.ArgumentMatchers.any());
    }

    private CustomerAccountService service() {
        return new CustomerAccountService(accounts, branches, products, balanceHolds, customerEligibility, kyc,
                workflows, privacy, ledger, audit, interestRates, fees);
    }

    private void authenticate(UUID userId, String authority) {
        var principal = new IdentityPrincipal(userId, "test-user", null,
                Set.of(new SimpleGrantedAuthority(authority)), IdentityUserStatus.ACTIVE);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
