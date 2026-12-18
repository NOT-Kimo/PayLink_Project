package com.paylink.fraud.domain;

import com.paylink.fraud.domain.FraudRuleChain.Bill;
import com.paylink.fraud.domain.FraudRuleChain.Customer;
import com.paylink.fraud.domain.FraudRuleChain.Decision;
import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.Outcome;
import com.paylink.fraud.domain.FraudRuleChain.PolicyLookup;
import com.paylink.fraud.domain.FraudRuleChain.Usage;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.payment.api.PaymentUsagePort;
import com.paylink.payment.api.PaymentUsagePort.UsageSnapshot;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AuditContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates admission fraud checks for one customer inside the caller's transaction. */
@Service
public class FraudAdmissionService {

  private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

  private final CustomerLookup customers;
  private final FraudRuleChain rules;
  private final Optional<PolicyLookup> policies;
  private final ObjectProvider<PaymentUsagePort> usagePorts;
  private final AccountAccessPort accounts;
  private final Clock clock;

  FraudAdmissionService(
      CustomerLookup customers,
      FraudRuleChain rules,
      Optional<PolicyLookup> policies,
      ObjectProvider<PaymentUsagePort> usagePorts,
      AccountAccessPort accounts,
      Optional<Clock> clock) {
    this.customers = customers;
    this.rules = rules;
    this.policies = policies;
    this.usagePorts = usagePorts;
    this.accounts = accounts;
    this.clock = clock.orElseGet(Clock::systemUTC);
  }

  @Transactional
  public Optional<Decision> check(UUID customerId, Bill bill, AuditContext auditContext) {
    Optional<Customer> found = customers.lockById(customerId);
    if (found.isEmpty()) {
      return Optional.empty();
    }
    Customer customer = found.get();
    Instant now = clock.instant();
    LocalDate cairoDay = LocalDate.ofInstant(now, CAIRO);
    if (!customer.active() || customer.restricted()) {
      return Optional.of(
          rules.check(customer, bill, new Usage(cairoDay, new BigDecimal("0.00"), 0)));
    }

    VerificationLevel level = customer.verificationLevel();
    LimitPolicy policy =
        policies
            .flatMap(lookup -> lookup.forLevel(level))
            .orElseThrow(() -> new IllegalStateException("No payment limit policy for " + level));
    PaymentUsagePort usagePort = usagePorts.getIfAvailable();
    if (usagePort == null) {
      throw new IllegalStateException("No payment usage port available");
    }
    UsageSnapshot usage =
        usagePort.usageFor(customer.id(), cairoDay, now.minus(policy.velocityWindow()), now);
    Decision decision =
        rules.check(
            customer,
            bill,
            new Usage(cairoDay, usage.usedBillPrincipal(), usage.recentDistinctAttempts()));
    if (decision.outcome() == Outcome.VELOCITY_LIMIT_EXCEEDED) {
      Instant blockedUntil =
          decision
              .blockedUntil()
              .orElseThrow(
                  () -> new IllegalStateException("Velocity decision is missing its block expiry"));
      accounts.applyVelocityBlock(customer.id(), blockedUntil, auditContext);
    }
    return Optional.of(decision);
  }
}
