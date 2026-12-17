package com.paylink.integration.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.integration.domain.CallbackEventStore;
import com.paylink.integration.domain.TopUpCallbackService;
import com.paylink.payment.api.PaymentResultPort;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Activates the callback route once Payments provides a live PaymentResultPort. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "paylink.integration.callbacks.enabled", havingValue = "true")
class CallbackConfiguration {

  @Bean
  CallbackEventStore callbackEventStore(JdbcTemplate jdbc, ObjectMapper json) {
    return new JdbcCallbackEventStore(jdbc, json);
  }

  @Bean
  TopUpCallbackService topUpCallbackService(
      CatalogPort catalog,
      PaymentResultPort payments,
      CallbackEventStore events,
      @Value("${paylink.integration.adapters.topupnet.biller-code:TOPUPNET}") String billerCode,
      ObjectProvider<Clock> clock) {
    return new TopUpCallbackService(
        catalog, payments, events, billerCode, clock.getIfAvailable(Clock::systemUTC));
  }
}
