package com.example.platform.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Prevents a local-only loan posting simulator from running in a production environment. */
@Configuration
public class ProductionSafetyValidation {

    @Bean
    static BeanFactoryPostProcessor validateProductionSafety(Environment environment) {
        return beanFactory -> validate(environment);
    }

    public static void validate(Environment environment) {
        boolean production = environment.acceptsProfiles(Profiles.of("prod"))
                || "prod".equalsIgnoreCase(environment.getProperty("app.environment", ""));
        boolean loanSimulationEnabled = environment.getProperty("loans.simulation.enabled", Boolean.class, false);
        if (production && loanSimulationEnabled) {
            throw new IllegalStateException(
                    "The sandbox loan simulator must remain disabled in the production environment");
        }
    }
}
