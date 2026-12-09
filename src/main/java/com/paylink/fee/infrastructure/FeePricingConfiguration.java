package com.paylink.fee.infrastructure;

import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fee.domain.FeeCalculator;
import com.paylink.fee.domain.FeeRuleSource;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnBean(FeeRuleSource.class)
public class FeePricingConfiguration {
  @Bean
  FeeQuotePort feeQuotes(
      FeeRuleSource source, @Value("${paylink.fees.commission-rate}") BigDecimal commissionRate) {
    return new FeeCalculator(source, commissionRate);
  }
}
