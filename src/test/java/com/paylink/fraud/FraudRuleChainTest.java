package com.paylink.fraud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(FraudRuleChainTest.Fixture.class)
class FraudRuleChainTest {
  @TestConfiguration(proxyBeanMethods = false)
  @ComponentScan(basePackageClasses = FraudRuleChain.class)
  static class Fixture {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneId.of("Africa/Cairo"));
    }

    @Bean
    PolicyLookup policies() {
      var verified = new LimitPolicy(egp("5.00"), egp("10000.00"), egp("30000.00"));
      return level ->
          level == VerificationLevel.VERIFIED ? Optional.of(verified) : Optional.empty();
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

  private static BigDecimal egp(String value) {
    return new BigDecimal(value);
  }
}
