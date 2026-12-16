package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.CustomerLookup;
import com.paylink.fraud.domain.FraudRuleChain.Customer;
import com.paylink.wallet.api.AccountAccessPort;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts the wallet account access port to the fraud customer view. */
@Component
class AccountAccessCustomerLookup implements CustomerLookup {

  private final AccountAccessPort accounts;
  private final Clock clock;

  AccountAccessCustomerLookup(AccountAccessPort accounts, Optional<Clock> clock) {
    this.accounts = accounts;
    this.clock = clock.orElseGet(Clock::systemUTC);
  }

  @Override
  public Optional<Customer> findById(UUID customerId) {
    return Optional.empty();
  }
}
