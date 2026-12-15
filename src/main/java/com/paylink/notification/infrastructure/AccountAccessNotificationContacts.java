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
 * <p>The frozen account contract exposes an email and an optional phone number. It does not expose
 * a device push token, so push delivery remains a synthetic fixture until the account contract and
 * schema add one.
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
                new NotificationContact(contact.accountId(), contact.phone().orElse(null), null));
  }
}
