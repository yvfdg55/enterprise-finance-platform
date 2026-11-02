package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.platform.reconciliation.application.FinancialReconciliationScheduler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.EnableScheduling;

class PlatformSchedulingConfigurationTests {
    @Test
    void applicationEnablesSpringScheduling() {
        assertTrue(PlatformApplication.class.isAnnotationPresent(EnableScheduling.class));
    }

    @Test
    void financialReconciliationSchedulerIsExplicitlyOptIn() {
        ConditionalOnProperty condition = FinancialReconciliationScheduler.class
                .getAnnotation(ConditionalOnProperty.class);
        assertTrue(condition != null);
        assertTrue(condition.havingValue().equals("true"));
        assertTrue(condition.name().length == 1);
        assertTrue(condition.name()[0].equals("reconciliation.scheduler.enabled"));
    }
}
