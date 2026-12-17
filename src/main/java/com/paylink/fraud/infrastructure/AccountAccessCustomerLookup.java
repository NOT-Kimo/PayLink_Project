package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.CustomerLookup;
import com.paylink.fraud.domain.FraudRuleChain.Customer;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import java.time.Clock;
import java.time.Instant;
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
    return accounts.findById(customerId).map(this::map);
  }

  @Override
  public Optional<Customer> lockById(UUID customerId) {
    return accounts.lockCustomer(customerId).map(this::map);
  }

  private Customer map(AccountAccess account) {
    Instant now = clock.instant();
    boolean restricted =
        account
            .restriction()
            .filter(
                restriction ->
                    restriction.expiresAt().isEmpty() || restriction.expiresAt().get().isAfter(now))
            .isPresent();
    return new Customer(
        account.accountId(),
        VerificationLevel.valueOf(account.verificationLevel()),
        "ACTIVE".equals(account.status()),
        restricted);
  }
}
