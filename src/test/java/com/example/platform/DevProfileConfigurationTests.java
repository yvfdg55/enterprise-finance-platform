package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import javax.sql.DataSource;

import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.identity.authorization.IdentityAuthorizationAuditRepository;
import com.example.platform.identity.mfa.persistence.IdentityMfaFactorRepository;
import com.example.platform.persistence.probe.PlatformMigrationProbeRepository;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration"
})
@ActiveProfiles("dev")
class DevProfileConfigurationTests {

    @Autowired
    private DataSource dataSource;

    @MockBean
    private PlatformMigrationProbeRepository repository;

    @MockBean
    private IdentityUserRepository identityUserRepository;

    @MockBean
    private IdentityRoleRepository identityRoleRepository;

    @MockBean
    private IdentityPermissionRepository identityPermissionRepository;

    @MockBean
    private IdentityMfaFactorRepository identityMfaFactorRepository;

    @MockBean
    private IdentityAuthorizationAuditRepository identityAuthorizationAuditRepository;

    @MockBean
    private CustomerProfileRepository customerProfileRepository;

    @DynamicPropertySource
    static void datasourceEnvironment(DynamicPropertyRegistry registry) {
        registry.add("DATABASE_URL", () -> "jdbc:postgresql://127.0.0.1:1/dev_profile_probe");
        registry.add("DATABASE_USERNAME", () -> "profile_probe");
        registry.add("DATABASE_PASSWORD", () -> UUID.randomUUID().toString());
    }

    @Test
    void readsDatasourceSettingsFromEnvironmentProperties() {
        HikariDataSource hikariDataSource = (HikariDataSource) dataSource;
        assertEquals("jdbc:postgresql://127.0.0.1:1/dev_profile_probe", hikariDataSource.getJdbcUrl());
        assertEquals("profile_probe", hikariDataSource.getUsername());
    }
}
