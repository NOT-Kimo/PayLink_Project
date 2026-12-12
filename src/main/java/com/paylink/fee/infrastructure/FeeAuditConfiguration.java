package com.paylink.fee.infrastructure;

import com.paylink.fee.domain.FeeRuleAudit;
import com.paylink.wallet.api.AuditPort;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FeeStoreConfiguration.class)
@ConditionalOnBean(AuditPort.class)
@ConditionalOnMissingBean(FeeRuleAudit.class)
public class FeeAuditConfiguration {
  @Bean
  FeeRuleAudit feeRuleAudit(AuditPort auditPort, ObjectProvider<Clock> clock) {
    return new AuditPortFeeRuleAudit(auditPort, clock.getIfAvailable(Clock::systemUTC));
  }
}
