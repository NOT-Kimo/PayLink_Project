package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.wallet.api.AccountAccessPort;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adapts the wallet account contact read port to notification destinations.
 *
 * <p>The account contract exposes an email, an optional phone number, and an optional device push
 * token so notification delivery can use real destinations for SMS and push.
 */
final class AccountAccessNotificationContacts implements NotificationContactDirectory {
  private final AccountAccessPort accounts;

  AccountAccessNotificationContacts(AccountAccessPort accounts) {
    this.accounts = Objects.requireNonNull(accounts, "An account access port is required");
  }

  @Override
  public Optional<NotificationContact> findContact(UUID accountId) {
    return accounts
        .findContact(accountId)
        .map(
            contact ->
                new NotificationContact(
                    contact.accountId(),
                    contact.phone().orElse(null),
                    contact.pushToken().orElse(null)));
  }
}
