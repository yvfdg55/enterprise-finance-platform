package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.ApplicationContext;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class PlatformApplicationTests {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private Environment environment;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void applicationContextLoads() {
        assertEquals("test", environment.getProperty("app.environment"));
    }

    @Test
    void testProfileUsesItsIsolatedDatabaseAndRunsFlywayMigration() {
        assertEquals("jdbc:postgresql://localhost:5433/platform_test",
                environment.getProperty("spring.datasource.url"));
        assertEquals("validate", environment.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertFalse(environment.getProperty("spring.jpa.open-in-view", Boolean.class));
        assertTrue(applicationContext.containsBean("dataSource"));
        assertTrue(applicationContext.containsBean("flyway"));
        assertTrue(applicationContext.containsBean("entityManagerFactory"));

        Integer migrationCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = TRUE",
                Integer.class);
        Integer probeTableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'platform_migration_probe'",
                Integer.class);
        assertEquals(1, migrationCount);
        assertEquals(1, probeTableCount);
    }
}
