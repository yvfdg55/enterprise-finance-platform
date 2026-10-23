package com.example.platform.identity.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentitySessionInvalidationService {

    private final JdbcTemplate jdbcTemplate;

    public IdentitySessionInvalidationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int invalidateSessions(String principalName) {
        if (principalName == null || principalName.isBlank()) {
            return 0;
        }
        return jdbcTemplate.update("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", principalName);
    }
}
