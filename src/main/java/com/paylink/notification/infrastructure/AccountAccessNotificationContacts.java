package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.wallet.api.AccountAccessPort;
import java.util.Optional;
import java.util.UUID;

final class AccountAccessNotificationContacts implements NotificationContactDirectory {

  AccountAccessNotificationContacts(AccountAccessPort accounts) {}

  @Override
  public Optional<NotificationContact> findContact(UUID accountId) {
    throw new UnsupportedOperationException("Notification contact adapter not implemented");
  }
}
