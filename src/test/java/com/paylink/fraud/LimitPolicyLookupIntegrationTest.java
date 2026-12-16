package com.paylink.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.PolicyLookup;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class LimitPolicyLookupIntegrationTest {

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private ObjectProvider<PolicyLookup> policies;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void returnsSeededBasicPolicy() {
    var expected =
        new LimitPolicy(
            egp("5.00"),
            egp("10000.00"),
            egp("5000.00"),
            5,
            Duration.ofSeconds(60),
            Duration.ofSeconds(600));

    assertThat(lookup().forLevel(VerificationLevel.BASIC)).contains(expected);
  }

  @Test
  void returnsSeededVerifiedPolicy() {
    var expected =
        new LimitPolicy(
            egp("5.00"),
            egp("10000.00"),
            egp("30000.00"),
            5,
            Duration.ofSeconds(60),
            Duration.ofSeconds(600));

    assertThat(lookup().forLevel(VerificationLevel.VERIFIED)).contains(expected);
  }

  @Test
  @Transactional
  void returnsEmptyWhenNoEffectivePolicyRowExists() {
    PolicyLookup lookup = lookup();
    jdbc.update("DELETE FROM limit_policies WHERE verification_level = 'VERIFIED'");

    assertThat(lookup.forLevel(VerificationLevel.VERIFIED)).isEmpty();
  }

  private PolicyLookup lookup() {
    PolicyLookup available = policies.getIfAvailable();
    assertThat(available).as("a DB-backed PolicyLookup bean").isNotNull();
    return available;
  }

  private static BigDecimal egp(String value) {
    return new BigDecimal(value);
  }
}
