package com.paylink.reconciliation.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.events.api.OutboxPort;
import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.reconciliation.domain.SettlementFileReadyPublisher;
import com.paylink.reconciliation.domain.SettlementReconciliationService;
import com.paylink.reconciliation.domain.SettlementStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs when reconciliation persistence is enabled; the V11 tables are created by Flyway's default
 * scan (classpath:db/migration plus classpath:db/reconciliation).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(ReconciliationProperties.class)
@ConditionalOnProperty(name = "paylink.reconciliation.persistence-enabled", havingValue = "true")
class ReconciliationConfiguration {

  @Bean
  JdbcSettlementStore settlementStore(JdbcTemplate jdbc, ObjectMapper json) {
    return new JdbcSettlementStore(jdbc, json);
  }

  @Bean
  SettlementFileReadyPublisher settlementFileReadyPublisher(ApplicationEventPublisher events) {
    return new SpringSettlementFileReadyPublisher(events);
  }

  @Bean
  SettlementReconciliationService settlementReconciliationService(
      CatalogPort catalog,
      PaymentLookupPort payments,
      PaymentResultPort results,
      SettlementStore store,
      SettlementFileReadyPublisher events,
      OutboxPort outbox,
      ObjectMapper json,
      ObjectProvider<Clock> clock) {
    return new SettlementReconciliationService(
        catalog,
        payments,
        results,
        store,
        events,
        outbox,
        json,
        clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  SettlementReconciliationJob settlementReconciliationJob(
      SettlementReconciliationService reconciliation, ReconciliationProperties properties) {
    return new SettlementReconciliationJob(reconciliation, properties);
  }
}
