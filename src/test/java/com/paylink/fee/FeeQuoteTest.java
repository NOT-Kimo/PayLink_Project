package com.paylink.fee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fee.domain.FeeRule;
import com.paylink.fee.domain.FeeRuleSource;
import com.paylink.fee.domain.FeeStrategy;
import com.paylink.fee.infrastructure.FeePricingConfiguration;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(FeeQuoteTest.PricingFixture.class)
@TestPropertySource(properties = "paylink.fees.commission-rate=0.40")
class FeeQuoteTest {
  private static final Service ELECTRICITY = new Service("ELECTROCO", 1, 11);
  private static final Service WATER = new Service("AQUACO", 2, 12);
  private static final Service MOBILE = new Service("TOPUPNET", 3, 13);
  private static final Service INTERNET = new Service("NETCO", 4, 14);
  private static final UUID ELECTRICITY_PROMOTION = new UUID(0, 21);
  private static final Instant PROMO_START = Instant.parse("2026-12-10T00:00:00Z");
  private static final Instant PROMO_END = Instant.parse("2026-12-11T00:00:00Z");
  private static final Instant BEFORE_PROMO = PROMO_START.minusSeconds(1);

  @TestConfiguration(proxyBeanMethods = false)
  @ImportAutoConfiguration(FeePricingConfiguration.class)
  static class PricingFixture {
    @Bean
    FeeRuleSource ruleSource() {
      var fixed = new FeeStrategy.Fixed(new BigDecimal("2.50"));
      var mobile = new FeeStrategy.Percentage(new BigDecimal("0.015"), new BigDecimal("1.00"));
      BigDecimal boundary = new BigDecimal("200.00");
      var internet =
          new FeeStrategy.Tiered(
              List.of(
                  new FeeStrategy.Tier(BigDecimal.ZERO, boundary, new BigDecimal("2.00")),
                  new FeeStrategy.Tier(boundary, null, new BigDecimal("4.00"))));
      Map<UUID, List<FeeRule>> byService =
          Map.of(
              ELECTRICITY.id(),
                  List.of(
                      new FeeRule(ELECTRICITY.feeRuleId(), fixed, true, BEFORE_PROMO, null),
                      new FeeRule(new UUID(0, 15), fixed, false, Instant.EPOCH, null),
                      new FeeRule(new UUID(0, 16), fixed, true, Instant.EPOCH, BEFORE_PROMO)),
              WATER.id(), List.of(ordinary(WATER, fixed)),
              MOBILE.id(), List.of(ordinary(MOBILE, mobile)),
              INTERNET.id(), List.of(ordinary(INTERNET, internet)));
      Map<String, List<FeeRule>> byBiller =
          Map.of(
              ELECTRICITY.billerCode(),
              List.of(
                  new FeeRule(
                      ELECTRICITY_PROMOTION,
                      new FeeStrategy.Promotion(),
                      true,
                      PROMO_START,
                      PROMO_END)));
      return (serviceId, billerCode, pricedAt) -> {
        var candidates = new ArrayList<>(byService.getOrDefault(serviceId, List.of()));
        candidates.addAll(byBiller.getOrDefault(billerCode, List.of()));
        return candidates;
      };
    }

    private static FeeRule ordinary(Service service, FeeStrategy strategy) {
      return new FeeRule(service.feeRuleId(), strategy, true, Instant.EPOCH, null);
    }
  }

  private record Service(String billerCode, UUID id, UUID feeRuleId) {
    Service(String billerCode, long serviceId, long ruleId) {
      this(billerCode, new UUID(0, serviceId), new UUID(0, ruleId));
    }
  }

  @Autowired private ObjectProvider<FeeQuotePort> providers;
  private FeeQuotePort pricing;

  @BeforeEach
  void obtainQuoteProvider() {
    pricing = providers.getIfAvailable();
    assertNotNull(pricing, "Payments must be able to obtain a FeeQuotePort from the fee module");
  }

  @Test
  void electricityAndWaterChargeTheFixedFee() {
    assertCustomerQuote(ELECTRICITY, "350.00", "2.50", "352.50");
    assertCustomerQuote(WATER, "350.00", "2.50", "352.50");
  }

  @Test
  void agentReceivesAnEstimateBasedOnTheFee() {
    FeeQuote quote = quote(ELECTRICITY, "350.00", true, BEFORE_PROMO);
    assertAmounts(quote, "2.50", "352.50");
    assertEquals(Optional.empty(), quote.promotionRuleId());
    assertAgentEstimate(quote, "1.00");
  }

  @Test
  void agentCommissionUsesTheRoundedServiceFee() {
    FeeQuote quote = quote(MOBILE, "67.55", true, BEFORE_PROMO);
    assertAmounts(quote, "1.01", "68.56");
    assertAgentEstimate(quote, "0.40");
  }

  @ParameterizedTest
  @CsvSource({"50.00, 1.00, 51.00", "100.34, 1.51, 101.85", "67.00, 1.01, 68.01"})
  void mobileUsesThePercentageWithAMinimumAndHalfUpRounding(
      String principal, String fee, String total) {
    assertCustomerQuote(MOBILE, principal, fee, total);
  }

  @ParameterizedTest
  @CsvSource({"200.00, 2.00, 202.00", "200.01, 4.00, 204.01"})
  void internetUsesTheLowerTierThroughItsUpperBound(String principal, String fee, String total) {
    assertCustomerQuote(INTERNET, principal, fee, total);
  }

  @Test
  void promotionIncludesItsStartAndKeepsTheOrdinaryRuleAndCommissionRate() {
    for (Instant pricedAt : new Instant[] {PROMO_START, PROMO_END.minusSeconds(1)}) {
      FeeQuote quote = quote(ELECTRICITY, "350.00", true, pricedAt);
      assertAmounts(quote, "0.00", "350.00");
      assertEquals(Optional.of(ELECTRICITY_PROMOTION), quote.promotionRuleId());
      assertAgentEstimate(quote, "0.00");
    }
  }

  @Test
  void promotionEndsAtTheExclusiveBoundary() {
    FeeQuote quote = quote(ELECTRICITY, "350.00", true, PROMO_END);
    assertAmounts(quote, "2.50", "352.50");
    assertEquals(Optional.empty(), quote.promotionRuleId());
    assertAgentEstimate(quote, "1.00");
  }

  @Test
  void electricityPromotionDoesNotChangeWaterPricing() {
    FeeQuote quote = quote(WATER, "350.00", true, PROMO_START);
    assertAmounts(quote, "2.50", "352.50");
    assertEquals(Optional.empty(), quote.promotionRuleId());
    assertAgentEstimate(quote, "1.00");
  }

  private FeeQuote quote(
      Service service, String principal, boolean agentAssisted, Instant pricedAt) {
    FeeQuote quote =
        pricing.quote(
            service.id(), service.billerCode(), new BigDecimal(principal), agentAssisted, pricedAt);
    assertEquals(service.feeRuleId(), quote.feeRuleId());
    return quote;
  }

  private void assertCustomerQuote(Service service, String principal, String fee, String total) {
    FeeQuote quote = quote(service, principal, false, BEFORE_PROMO);
    assertAmounts(quote, fee, total);
    assertEquals(Optional.empty(), quote.promotionRuleId());
    assertEquals(Optional.empty(), quote.agentCommission());
  }

  private static void assertAmounts(FeeQuote quote, String fee, String total) {
    assertEquals(new BigDecimal(fee), quote.fee());
    assertEquals(new BigDecimal(total), quote.total());
  }

  private static void assertAgentEstimate(FeeQuote quote, String amount) {
    FeeQuote.CommissionEstimate estimate = quote.agentCommission().orElseThrow();
    assertThat(estimate.rate()).isEqualByComparingTo("0.40");
    assertEquals(new BigDecimal(amount), estimate.amount());
  }
}
