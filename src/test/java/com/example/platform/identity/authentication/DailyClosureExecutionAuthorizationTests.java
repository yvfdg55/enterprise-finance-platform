package com.example.platform.identity.authentication;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import java.util.UUID;

import com.example.platform.closing.application.DailyClosureService;
import com.example.platform.closing.persistence.DailyClosureRepository;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.reconciliation.application.FinancialReconciliationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class DailyClosureExecutionAuthorizationTests {
    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void startAuthorityCannotExecuteDailyClosure() {
        IdentityPrincipal principal = new IdentityPrincipal(UUID.randomUUID(), "starter", null,
                Set.of(new SimpleGrantedAuthority("operations:eod:start")), IdentityUserStatus.ACTIVE);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        DailyClosureService service = new DailyClosureService(
                org.mockito.Mockito.mock(DailyClosureRepository.class),
                org.mockito.Mockito.mock(JdbcTemplate.class),
                org.mockito.Mockito.mock(FinancialReconciliationService.class));

        assertThrows(AccessDeniedException.class, () -> service.execute(UUID.randomUUID()));
    }
}
