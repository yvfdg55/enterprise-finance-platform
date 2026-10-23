package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.platform.persistence.probe.PlatformMigrationProbeRepository;
import com.example.platform.persistence.probe.PlatformMigrationProbeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class PlatformPersistenceIntegrationTests {

    private static final short PROBE_ID = 1;

    @Autowired
    private PlatformMigrationProbeRepository repository;

    @Autowired
    private PlatformMigrationProbeService service;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanTechnicalProbeRow() {
        removeTechnicalProbeRow();
    }

    @AfterEach
    void removeTechnicalProbeRowAfterTest() {
        removeTechnicalProbeRow();
    }

    private void removeTechnicalProbeRow() {
        if (repository.existsById(PROBE_ID)) {
            repository.deleteById(PROBE_ID);
        }
    }

    @Test
    void savesAndReadsEntityThroughTransactionalService() {
        service.record(PROBE_ID);

        var loaded = service.find(PROBE_ID);
        assertTrue(loaded.isPresent());
        assertEquals(PROBE_ID, loaded.orElseThrow().getId());
    }

    @Test
    void failedTransactionRollsBackPersistedChanges() {
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> transactionTemplate.execute(status -> {
            service.record(PROBE_ID);
            throw new IllegalStateException("intentional test rollback");
        }));

        assertFalse(service.find(PROBE_ID).isPresent());
    }
}
