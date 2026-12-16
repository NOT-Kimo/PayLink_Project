package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.LimitPolicyAdministration;
import com.paylink.fraud.domain.LimitPolicyAudit;
import com.paylink.fraud.domain.LimitPolicyStore;
import com.paylink.wallet.api.AuditPort;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnBean(AuditPort.class)
@ConditionalOnMissingBean(LimitPolicyAdministration.class)
public class LimitPolicyAdministrationConfiguration {

  @Bean
  LimitPolicyStore limitPolicyStore(EntityManager entities) {
    return new JpaLimitPolicyStore(entities);
  }

  @Bean
  LimitPolicyAudit limitPolicyAudit(AuditPort auditPort, ObjectProvider<Clock> clock) {
    return new AuditPortLimitPolicyAudit(auditPort, clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  LimitPolicyAdministration limitPolicyAdministration(
      LimitPolicyStore store, LimitPolicyAudit audit, ObjectProvider<Clock> clock) {
    return new LimitPolicyAdministration(store, audit, clock.getIfAvailable(Clock::systemUTC));
  }
}
