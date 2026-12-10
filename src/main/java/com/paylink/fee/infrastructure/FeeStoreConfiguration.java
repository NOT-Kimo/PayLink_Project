package com.paylink.fee.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.fee.domain.FeeRuleAdministration;
import com.paylink.fee.domain.FeeRuleAudit;
import com.paylink.fee.domain.FeeRuleCatalog;
import com.paylink.fee.domain.FeeRuleStore;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FeePricingConfiguration.class)
// Only the PostgreSQL fee tests enable persistence while V5 is outside the default scan.
@ConditionalOnProperty(name = "paylink.fees.persistence-enabled", havingValue = "true")
public class FeeStoreConfiguration {
  @Bean
  FeeRuleCatalog feeRuleCatalog(CatalogPort catalog) {
    return serviceId ->
        catalog
            .findService(serviceId)
            .map(
                service ->
                    new FeeRuleCatalog.Service(
                        service.billerId(),
                        service.billerCode(),
                        service.minAmount(),
                        service.maxAmount()));
  }

  @Bean
  JpaFeeRuleStore feeRuleStore(EntityManager entityManager, FeeRuleCatalog catalog) {
    return new JpaFeeRuleStore(entityManager, catalog);
  }

  @Bean
  @ConditionalOnBean(FeeRuleAudit.class)
  FeeRuleAdministration feeRuleAdministration(
      FeeRuleStore store, FeeRuleCatalog catalog, FeeRuleAudit audit, ObjectProvider<Clock> clock) {
    return new FeeRuleAdministration(store, catalog, audit, clock.getIfAvailable(Clock::systemUTC));
  }
}
