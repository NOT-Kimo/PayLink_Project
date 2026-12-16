package com.paylink.fraud.domain;

import com.paylink.fraud.domain.FraudRuleChain.Customer;
import java.util.Optional;
import java.util.UUID;

/** Loads the fraud view of a customer account through the wallet account port. */
public interface CustomerLookup {

  Optional<Customer> findById(UUID customerId);
}
