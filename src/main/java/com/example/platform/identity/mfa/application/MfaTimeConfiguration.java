package com.example.platform.identity.mfa.application;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MfaTimeConfiguration {
    @Bean
    Clock mfaClock() {
        return Clock.systemUTC();
    }
}
