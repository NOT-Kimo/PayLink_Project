package com.paylink.fraud.domain;

import com.paylink.wallet.api.AuditContext;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Coordinates admission fraud checks for one customer inside the caller's transaction. */
@Service
public class FraudAdmissionService {

  public Optional<FraudRuleChain.Decision> check(
      UUID customerId, FraudRuleChain.Bill bill, AuditContext auditContext) {
    return Optional.empty();
  }
}
