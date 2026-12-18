package com.paylink.events.infrastructure;

import java.time.Clock;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.ObjectMapper;

/** Wires the shared V12 transactional outbox and its RabbitMQ relay. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
class OutboxConfiguration {

  @Bean
  JdbcOutboxAdapter jdbcOutboxAdapter(JdbcTemplate jdbc, ObjectMapper json) {
    return new JdbcOutboxAdapter(jdbc, json);
  }

  @Bean
  @ConditionalOnProperty(name = "paylink.events.relay.enabled", havingValue = "true")
  RabbitOutboxPublisher rabbitOutboxPublisher(
      RabbitTemplate rabbit, ObjectMapper json, OutboxProperties properties) {
    return new RabbitOutboxPublisher(rabbit, json, properties.confirmTimeout());
  }

  @Bean
  @ConditionalOnProperty(name = "paylink.events.relay.enabled", havingValue = "true")
  OutboxRelay outboxRelay(
      JdbcOutboxAdapter outbox,
      RabbitOutboxPublisher publisher,
      OutboxProperties properties,
      ObjectProvider<Clock> clock) {
    return new OutboxRelay(outbox, publisher, properties, clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  @ConditionalOnProperty(name = "paylink.events.relay.enabled", havingValue = "true")
  OutboxRelayJob outboxRelayJob(OutboxRelay relay) {
    return new OutboxRelayJob(relay);
  }
}
