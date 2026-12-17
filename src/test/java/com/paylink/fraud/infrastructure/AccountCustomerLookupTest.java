package com.paylink.fraud.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paylink.fraud.domain.CustomerLookup;
import com.paylink.fraud.domain.FraudRuleChain.Customer;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AccountRestriction;
import com.paylink.wallet.api.AuditContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccountCustomerLookupTest {

  private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Africa/Cairo"));
  private static final UUID CUSTOMER_ID = new UUID(0, 1);

  private final FakeAccountAccessPort accounts = new FakeAccountAccessPort();
  private CustomerLookup lookup;

  @BeforeEach
  void setUp() {
    lookup = new AccountAccessCustomerLookup(accounts, Optional.of(CLOCK));
  }

  @Test
  void mapsActiveBasicUnrestrictedCustomer() {
    accounts.put(account("BASIC", "ACTIVE", Optional.empty()));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, false));
  }

  @Test
  void mapsActiveVerifiedUnrestrictedCustomer() {
    accounts.put(account("VERIFIED", "ACTIVE", Optional.empty()));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.VERIFIED, true, false));
  }

  @Test
  void mapsDisabledCustomerAsInactive() {
    accounts.put(account("BASIC", "DISABLED", Optional.empty()));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, false, false));
  }

  @Test
  void mapsManualRestrictionWithoutExpiryAsRestricted() {
    accounts.put(account("BASIC", "ACTIVE", Optional.of(restriction("MANUAL", Optional.empty()))));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, true));
  }

  @Test
  void mapsUnexpiredVelocityRestrictionAsRestricted() {
    accounts.put(
        account(
            "BASIC",
            "ACTIVE",
            Optional.of(restriction("VELOCITY", Optional.of(NOW.plusSeconds(600))))));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, true));
  }

  @Test
  void mapsExpiredRestrictionAsUnrestricted() {
    accounts.put(
        account(
            "BASIC",
            "ACTIVE",
            Optional.of(restriction("VELOCITY", Optional.of(NOW.minusSeconds(1))))));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, false));
  }

  @Test
  void mapsRestrictionExpiringExactlyNowAsUnrestricted() {
    accounts.put(
        account("BASIC", "ACTIVE", Optional.of(restriction("VELOCITY", Optional.of(NOW)))));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, false));
  }

  @Test
  void mapsDisabledCustomerWithRestrictionKeepingBothFlags() {
    accounts.put(
        account("VERIFIED", "DISABLED", Optional.of(restriction("MANUAL", Optional.empty()))));

    assertThat(lookup.findById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.VERIFIED, false, true));
  }

  @Test
  void unknownAccountReturnsEmpty() {
    assertThat(lookup.findById(CUSTOMER_ID)).isEmpty();
  }

  @Test
  void lockByIdMapsLockedCustomer() {
    accounts.put(account("BASIC", "ACTIVE", Optional.empty()));

    assertThat(lookup.lockById(CUSTOMER_ID))
        .contains(new Customer(CUSTOMER_ID, VerificationLevel.BASIC, true, false));
    assertThat(accounts.lockedIds()).contains(CUSTOMER_ID);
  }

  @Test
  void lockByIdReturnsEmptyForUnknownAccount() {
    assertThat(lookup.lockById(CUSTOMER_ID)).isEmpty();
    assertThat(accounts.lockedIds()).contains(CUSTOMER_ID);
  }

  @Test
  void unknownVerificationLevelFailsFast() {
    accounts.put(account("GOLD", "ACTIVE", Optional.empty()));

    assertThatThrownBy(() -> lookup.findById(CUSTOMER_ID))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static AccountAccess account(
      String level, String status, Optional<AccountRestriction> restriction) {
    return new AccountAccess(CUSTOMER_ID, Optional.empty(), "CUSTOMER", level, status, restriction);
  }

  private static AccountRestriction restriction(String source, Optional<Instant> expiresAt) {
    return new AccountRestriction(source, source + "_REVIEW", expiresAt);
  }

  private static final class FakeAccountAccessPort implements AccountAccessPort {
    private final Map<UUID, AccountAccess> byId = new HashMap<>();
    private final Set<UUID> lockedIds = new HashSet<>();

    void put(AccountAccess account) {
      byId.put(account.accountId(), account);
    }

    Set<UUID> lockedIds() {
      return lockedIds;
    }

    @Override
    public Optional<AccountAccess> findById(UUID accountId) {
      return Optional.ofNullable(byId.get(accountId));
    }

    @Override
    public Optional<AccountAccess> lockCustomer(UUID customerId) {
      lockedIds.add(customerId);
      return findById(customerId);
    }

    @Override
    public Optional<AccountContact> findContact(UUID accountId) {
      return Optional.empty();
    }

    @Override
    public void applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext audit) {
      throw new UnsupportedOperationException("not used by mapping tests");
    }
  }
}
