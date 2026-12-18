package com.paylink.wallet.domain;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PushTokenService {

  private final PushTokenStore store;

  public PushTokenService(PushTokenStore store) {
    this.store = Objects.requireNonNull(store);
  }

  @Transactional
  public void register(UUID accountId, String pushToken) {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(pushToken);
    if (!store.updateCustomerPushToken(accountId, pushToken)) {
      throw new AccountNotFoundException();
    }
  }

  public static class AccountNotFoundException extends RuntimeException {
    private AccountNotFoundException() {
      super("Customer account not found");
    }
  }
}
