package com.example.platform;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import jakarta.persistence.EntityManagerFactory;

@TestConfiguration(proxyBeanMethods = false)
class CommitAcknowledgementFaultConfiguration {
    @Bean(name = "transactionManager")
    @Primary
    CommitAcknowledgementFaultTransactionManager commitAcknowledgementFaultTransactionManager(
            EntityManagerFactory entityManagerFactory) {
        return new CommitAcknowledgementFaultTransactionManager(new JpaTransactionManager(entityManagerFactory));
    }
}
