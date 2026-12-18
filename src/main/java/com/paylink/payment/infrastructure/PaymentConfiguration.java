package com.paylink.payment.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.events.api.OutboxPort;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fraud.domain.FraudAdmissionService;
import com.paylink.integration.api.BillerPort;
import com.paylink.notification.api.NotificationReadPort;
import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.domain.BillInquiryService;
import com.paylink.payment.domain.BillInquiryStore;
import com.paylink.payment.domain.BillerInquiryPort;
import com.paylink.payment.domain.PaymentAdmissionService;
import com.paylink.payment.domain.PaymentDispatchService;
import com.paylink.payment.domain.PaymentResolutionService;
import com.paylink.payment.domain.PaymentStatusService;
import com.paylink.payment.domain.PaymentStore;
import com.paylink.payment.domain.PaymentUnknownRetryService;
import com.paylink.payment.domain.SupportPaymentService;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentProperties.class)
class PaymentConfiguration {

  @Bean
  @ConditionalOnProperty(name = "paylink.billers.inquiry.fixture-enabled", havingValue = "true")
  @ConditionalOnMissingBean(BillerInquiryPort.class)
  BillerInquiryPort fixtureBillerInquiryPort(
      @Value("${paylink.billers.fixture.bill-amount:350.00}") BigDecimal billAmount) {
    return new FixtureBillerInquiryAdapter(billAmount);
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.billers.inquiry.fixture-enabled",
      havingValue = "false",
      matchIfMissing = true)
  @ConditionalOnMissingBean(BillerInquiryPort.class)
  BillerInquiryPort billerPortInquiryPort(BillerPort billers) {
    return new BillerPortInquiryAdapter(billers);
  }

  @Bean
  BillInquiryService billInquiryService(
      CatalogPort catalog,
      FeeQuotePort feeQuotes,
      BillInquiryStore store,
      AccountAccessPort accounts,
      ObjectProvider<BillerInquiryPort> billerInquiries,
      ObjectProvider<Clock> clock,
      PaymentProperties properties) {
    return new BillInquiryService(
        catalog,
        feeQuotes,
        store,
        accounts,
        billerInquiries,
        clock.getIfAvailable(Clock::systemUTC),
        properties.quoteValidity());
  }

  @Bean
  PaymentAdmissionService paymentAdmissionService(
      BillInquiryStore inquiries,
      CatalogPort catalog,
      FeeQuotePort feeQuotes,
      FraudAdmissionService fraud,
      AccountAccessPort accounts,
      WalletPort wallets,
      IdempotencyPort idempotency,
      PaymentStore payments,
      ObjectMapper json,
      ApplicationEventPublisher events,
      ObjectProvider<Clock> clock) {
    return new PaymentAdmissionService(
        inquiries,
        catalog,
        feeQuotes,
        fraud,
        accounts,
        wallets,
        idempotency,
        payments,
        json,
        events,
        clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  PaymentStatusService paymentStatusService(PaymentStore payments) {
    return new PaymentStatusService(payments);
  }

  @Bean
  PaymentDispatchService paymentDispatchService(
      CatalogPort catalog,
      BillerPort billers,
      PaymentStore payments,
      PaymentProperties properties,
      ObjectProvider<Clock> clock) {
    return new PaymentDispatchService(
        catalog,
        billers,
        payments,
        properties.dispatchDeadline(),
        clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.payments.dispatch-enabled",
      havingValue = "true",
      matchIfMissing = true)
  PaymentAdmittedListener paymentAdmittedListener(PaymentDispatchService dispatch) {
    return new PaymentAdmittedListener(dispatch);
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.payments.dispatch-enabled",
      havingValue = "true",
      matchIfMissing = true)
  ApplicationRunner paymentDispatchRecoveryRunner(PaymentDispatchService dispatch) {
    return args -> dispatch.resumePending();
  }

  @Bean
  PaymentResultPort paymentResultPort(
      PaymentStore payments,
      WalletPort wallets,
      CatalogPort catalog,
      ApplicationEventPublisher events,
      OutboxPort outbox,
      ObjectMapper json,
      PlatformTransactionManager transactionManager,
      ObjectProvider<Clock> clock) {
    return new PaymentResolutionService(
        payments,
        wallets,
        catalog,
        events,
        outbox,
        json,
        transactionManager,
        clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  PaymentUnknownRetryService paymentUnknownRetryService(
      PaymentStore payments,
      CatalogPort catalog,
      BillerPort billers,
      PaymentResultPort results,
      PaymentProperties properties,
      ObjectProvider<Clock> clock) {
    return new PaymentUnknownRetryService(
        payments,
        catalog,
        billers,
        results,
        properties.unknownRetryOffsets(),
        clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.payments.retry-worker-enabled",
      havingValue = "true",
      matchIfMissing = true)
  PaymentUnknownRetryJob paymentUnknownRetryJob(PaymentUnknownRetryService retries) {
    return new PaymentUnknownRetryJob(retries);
  }

  @Bean
  PaymentLookupPort paymentLookupPort(JdbcTemplate jdbc) {
    return new JdbcPaymentLookup(jdbc);
  }

  @Bean
  SupportPaymentService supportPaymentService(
      PaymentStore payments, WalletPort wallets, NotificationReadPort notifications) {
    return new SupportPaymentService(payments, wallets, notifications);
  }
}
