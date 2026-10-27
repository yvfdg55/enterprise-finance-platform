package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.platform.config.ProductionSafetyValidation;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionSafetyValidationTests {

    @Test
    void productionProfileRejectsEnabledLoanSimulation() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("loans.simulation.enabled", "true");

        assertThrows(IllegalStateException.class, () -> ProductionSafetyValidation.validate(environment));
    }

    @Test
    void productionProfileAllowsSimulatorOnlyWhenItRemainsDisabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("loans.simulation.enabled", "false");

        assertDoesNotThrow(() -> ProductionSafetyValidation.validate(environment));
    }

    @Test
    void productionEnvironmentPropertyAlsoBlocksEnabledLoanSimulation() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("app.environment", "prod");
        environment.setProperty("loans.simulation.enabled", "true");

        assertThrows(IllegalStateException.class, () -> ProductionSafetyValidation.validate(environment));
    }

    @Test
    void explicitTestProfileCanEnableTheSimulator() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        environment.setProperty("loans.simulation.enabled", "true");

        assertDoesNotThrow(() -> ProductionSafetyValidation.validate(environment));
    }
}
