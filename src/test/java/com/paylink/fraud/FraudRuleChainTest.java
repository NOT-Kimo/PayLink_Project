package com.paylink.fraud;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.paylink.fraud.domain.FraudAdmissionService;
import com.paylink.fraud.domain.FraudRuleChain;
import com.paylink.fraud.domain.FraudRuleChain.Bill;
import com.paylink.fraud.domain.FraudRuleChain.Customer;
import com.paylink.fraud.domain.FraudRuleChain.Decision;
import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.Outcome;
import com.paylink.fraud.domain.FraudRuleChain.PolicyLookup;
import com.paylink.fraud.domain.FraudRuleChain.Usage;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(FraudRuleChainTest.Fixture.class)
class FraudRuleChainTest {
  @TestConfiguration(proxyBeanMethods = false)
  @ComponentScan(
      basePackageClasses = FraudRuleChain.class,
      excludeFilters =
          @ComponentScan.Filter(
              type = FilterType.ASSIGNABLE_TYPE,
              classes = FraudAdmissionService.class))
  static class Fixture {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneId.of("Africa/Cairo"));
    }

    @Bean
    PolicyLookup policies() {
      int maxAttempts = 5;
      var window = Duration.ofSeconds(60);
      var blockDuration = Duration.ofMinutes(10);
      var basic =
          new LimitPolicy(
              egp("5.00"), egp("10000.00"), egp("5000.00"), maxAttempts, window, blockDuration);
      var verified =
          new LimitPolicy(
              egp("5.00"), egp("10000.00"), egp("30000.00"), maxAttempts, window, blockDuration);
      return level ->
          switch (level) {
            case BASIC -> Optional.of(basic);
            case VERIFIED -> Optional.of(verified);
          };
    }
  }

  @Autowired private ObjectProvider<FraudRuleChain> chains;
  @Autowired private Clock clock;

  @ParameterizedTest(name = "{0} EGP: {1}")
  @CsvSource({
    "4.99, BELOW_SINGLE_MINIMUM, 5.00",
    "5.00, ALLOWED,",
    "10000.00, ALLOWED,",
    "10000.01, ABOVE_SINGLE_MAXIMUM, 10000.00"
  })
  void enforcesInclusiveSinglePaymentBounds(String amount, Outcome expected, BigDecimal bound) {
    var customer = new Customer(new UUID(0, 1), VerificationLevel.VERIFIED, true, false);
    var bill = new Bill(egp(amount), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("0.00"), 0);

    FraudRuleChain chain = chains.getIfAvailable();
    assertNotNull(chain, "No FraudRuleChain implementation to evaluate " + amount + " EGP");

    var expectedDecision = new Decision(expected, Optional.ofNullable(bound));
    assertEquals(expectedDecision, chain.check(customer, bill, usage));
  }

  @ParameterizedTest(name = "{0} EGP with 4800.00 EGP already used: {1}")
  @CsvSource({"200.00, ALLOWED,", "200.01, DAILY_LIMIT_EXCEEDED, 5000.00"})
  void enforcesInclusiveBasicDailyLimit(String amount, String expectedOutcome, BigDecimal bound) {
    var customer = new Customer(new UUID(0, 2), VerificationLevel.BASIC, true, false);
    var bill = new Bill(egp(amount), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("4800.00"), 0);

    var decision = chains.getObject().check(customer, bill, usage);
    var expectedLimit = Optional.ofNullable(bound);
    assertAll(
        () -> assertEquals(expectedOutcome, decision.outcome().name(), "outcome"),
        () -> assertEquals(expectedLimit, decision.violatedLimit(), "violated limit"));
  }

  @ParameterizedTest(name = "{0} prior distinct attempts: {1}")
  @CsvSource({"4, ALLOWED,", "5, VELOCITY_LIMIT_EXCEEDED, 2026-12-10T10:10:00Z"})
  void enforcesDistinctAttemptVelocityLimit(
      int priorAttempts, Outcome expectedOutcome, String expectedBlockedUntil) {
    var customer = new Customer(new UUID(0, priorAttempts), VerificationLevel.BASIC, true, false);
    var bill = new Bill(egp("100.00"), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("0.00"), priorAttempts);

    var decision = chains.getObject().check(customer, bill, usage);
    var expectedExpiry = Optional.ofNullable(expectedBlockedUntil).map(Instant::parse);
    assertAll(
        () -> assertEquals(expectedOutcome, decision.outcome(), "outcome"),
        () -> assertEquals(Optional.empty(), decision.violatedLimit(), "violated limit"),
        () -> assertEquals(expectedExpiry, decision.blockedUntil(), "block expiry"));
  }

  @Test
  void allowsActiveUnrestrictedCustomer() {
    var customer = new Customer(new UUID(0, 3), VerificationLevel.BASIC, true, false);
    var bill = new Bill(egp("100.00"), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("0.00"), 0);

    var decision = chains.getObject().check(customer, bill, usage);

    assertAll(
        () -> assertEquals(Outcome.ALLOWED, decision.outcome(), "outcome"),
        () -> assertEquals(Optional.empty(), decision.violatedLimit(), "violated limit"),
        () -> assertEquals(Optional.empty(), decision.blockedUntil(), "block expiry"));
  }

  @Test
  void rejectsRestrictedCustomerWithoutLimitOrBlockExpiry() {
    var customer = new Customer(new UUID(0, 4), VerificationLevel.BASIC, true, true);
    var bill = new Bill(egp("100.00"), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("0.00"), 0);

    var decision = chains.getObject().check(customer, bill, usage);

    assertAll(
        () -> assertEquals(Outcome.ACCOUNT_RESTRICTED, decision.outcome(), "outcome"),
        () -> assertEquals(Optional.empty(), decision.violatedLimit(), "violated limit"),
        () -> assertEquals(Optional.empty(), decision.blockedUntil(), "block expiry"));
  }

  @Test
  void rejectsDisabledCustomerWithoutLimitOrBlockExpiry() {
    var customer = new Customer(new UUID(0, 5), VerificationLevel.BASIC, false, false);
    var bill = new Bill(egp("100.00"), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("0.00"), 0);

    var decision = chains.getObject().check(customer, bill, usage);

    assertAll(
        () -> assertEquals(Outcome.ACCOUNT_RESTRICTED, decision.outcome(), "outcome"),
        () -> assertEquals(Optional.empty(), decision.violatedLimit(), "violated limit"),
        () -> assertEquals(Optional.empty(), decision.blockedUntil(), "block expiry"));
  }

  @Test
  void rejectsRestrictedCustomerBeforeVelocityAndAmountChecks() {
    var customer = new Customer(new UUID(0, 6), VerificationLevel.BASIC, true, true);
    var bill = new Bill(egp("4.99"), egp("1.00"), egp("20000.00"));
    var usage = new Usage(LocalDate.now(clock), egp("4800.00"), 5);

    var decision = chains.getObject().check(customer, bill, usage);

    assertAll(
        () -> assertEquals(Outcome.ACCOUNT_RESTRICTED, decision.outcome(), "outcome"),
        () -> assertEquals(Optional.empty(), decision.violatedLimit(), "violated limit"),
        () -> assertEquals(Optional.empty(), decision.blockedUntil(), "block expiry"));
  }

  private static BigDecimal egp(String value) {
    return new BigDecimal(value);
  }
}
