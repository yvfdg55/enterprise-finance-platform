package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.EnableScheduling;

class PlatformSchedulingConfigurationTests {
    @Test
    void applicationEnablesSpringScheduling() {
        assertTrue(PlatformApplication.class.isAnnotationPresent(EnableScheduling.class));
    }
}
