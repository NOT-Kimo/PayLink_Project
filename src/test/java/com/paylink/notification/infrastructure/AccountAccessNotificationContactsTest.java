package com.paylink.notification.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.paylink.notification.domain.NotificationContact;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountAccessNotificationContactsTest {
  private static final UUID ACCOUNT_ID = new UUID(0, 1);

  @Test
  void mapsThePhoneNumberAndPushToken() {
    var accounts = mock(AccountAccessPort.class);
    when(accounts.findContact(ACCOUNT_ID))
        .thenReturn(
            Optional.of(
                new AccountContact(
                    ACCOUNT_ID,
                    "customer@example.test",
                    Optional.of("01000000001"),
                    Optional.of("push-token-1"))));

    var contacts = new AccountAccessNotificationContacts(accounts);

    assertEquals(
        Optional.of(new NotificationContact(ACCOUNT_ID, "01000000001", "push-token-1")),
        contacts.findContact(ACCOUNT_ID));
  }

  @Test
  void aContactWithoutPushTokenMapsPushAsMissing() {
    var accounts = mock(AccountAccessPort.class);
    when(accounts.findContact(ACCOUNT_ID))
        .thenReturn(
            Optional.of(
                new AccountContact(
                    ACCOUNT_ID,
                    "customer@example.test",
                    Optional.of("01000000001"),
                    Optional.empty())));

    var contacts = new AccountAccessNotificationContacts(accounts);

    assertEquals(
        Optional.of(new NotificationContact(ACCOUNT_ID, "01000000001", null)),
        contacts.findContact(ACCOUNT_ID));
  }

  @Test
  void aMissingPhoneCreatesNoSmsDestination() {
    var accounts = mock(AccountAccessPort.class);
    when(accounts.findContact(ACCOUNT_ID))
        .thenReturn(
            Optional.of(
                new AccountContact(
                    ACCOUNT_ID,
                    "customer@example.test",
                    Optional.empty(),
                    Optional.of("push-token-1"))));

    var contacts = new AccountAccessNotificationContacts(accounts);

    assertEquals(
        Optional.of(new NotificationContact(ACCOUNT_ID, null, "push-token-1")),
        contacts.findContact(ACCOUNT_ID));
  }

  @Test
  void anUnknownAccountHasNoContact() {
    var accounts = mock(AccountAccessPort.class);
    when(accounts.findContact(ACCOUNT_ID)).thenReturn(Optional.empty());

    var contacts = new AccountAccessNotificationContacts(accounts);

    assertEquals(Optional.empty(), contacts.findContact(ACCOUNT_ID));
  }
}
