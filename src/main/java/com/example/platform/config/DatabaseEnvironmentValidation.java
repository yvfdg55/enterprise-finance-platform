package com.example.platform.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
public class DatabaseEnvironmentValidation {

    private static final String TEST_DATABASE_URL = "jdbc:postgresql://localhost:5433/platform_test";

    @Bean
    static BeanFactoryPostProcessor validateDatabaseEnvironment(Environment environment) {
        return beanFactory -> {
            if (environment.acceptsProfiles(Profiles.of("prod"))) {
                requireNonBlank(environment, "prod", "DATABASE_URL", "DATABASE_USERNAME", "DATABASE_PASSWORD");
            } else if (environment.acceptsProfiles(Profiles.of("dev"))) {
                requireNonBlank(environment, "dev", "DATABASE_PASSWORD");
            } else if (environment.acceptsProfiles(Profiles.of("test"))) {
                requireNonBlank(environment, "test", "TEST_DATABASE_PASSWORD");
                String configuredUrl = environment.getProperty("spring.datasource.url");
                if (!TEST_DATABASE_URL.equals(configuredUrl)) {
                    throw new IllegalStateException("Active profile 'test' must use the isolated local test database at "
                            + TEST_DATABASE_URL);
                }
            }
        };
    }

    private static void requireNonBlank(Environment environment, String profile, String... variableNames) {
        List<String> missing = new ArrayList<>();
        for (String variableName : variableNames) {
            String value = environment.getProperty(variableName);
            if (value == null || value.isBlank()) {
                missing.add(variableName);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Active profile '" + profile
                    + "' requires non-empty environment variables: " + String.join(", ", missing));
        }
    }
}
