package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AccountRestriction;
import com.paylink.wallet.domain.AccountLoginStore.AccountSecurity;
import com.paylink.wallet.domain.AccountLoginStore.LoginAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Entity
@Table(name = "accounts")
class AccountEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "account_type", nullable = false, length = 16)
  private String accountType;

  @Column(name = "display_name", nullable = false, length = 120)
  private String displayName;

  @Column(nullable = false, length = 254)
  private String email;

  @Column(length = 20)
  private String phone;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  @Column(name = "push_token", length = 255)
  private String pushToken;

  @Column(name = "verification_level", nullable = false, length = 16)
  private String verificationLevel;

  // Authentication reads these fields; registration relies on the database defaults.
  @Column(nullable = false, length = 16, insertable = false, updatable = false)
  private String status;

  @Column(name = "is_blocked", nullable = false, insertable = false, updatable = false)
  private boolean blocked;

  @Column(name = "block_source", insertable = false, updatable = false, length = 16)
  private String blockSource;

  @Column(name = "block_reason_code", insertable = false, updatable = false, length = 80)
  private String blockReasonCode;

  @Column(name = "blocked_at", insertable = false, updatable = false)
  private Instant blockedAt;

  @Column(name = "blocked_until", insertable = false, updatable = false)
  private Instant blockedUntil;

  @OneToOne(mappedBy = "owner", fetch = FetchType.LAZY)
  private WalletEntity wallet;

  protected AccountEntity() {}

  static AccountEntity customer(
      String displayName, String email, String phone, String passwordHash) {
    return provisioned("CUSTOMER", displayName, email, phone, passwordHash);
  }

  static AccountEntity provisioned(
      String role, String displayName, String email, String phone, String passwordHash) {
    AccountEntity account = new AccountEntity();
    account.accountType = role;
    account.verificationLevel = "BASIC";
    account.displayName = displayName;
    account.email = email;
    account.phone = phone;
    account.passwordHash = passwordHash;
    return account;
  }

  UUID id() {
    return id;
  }

  String verificationLevel() {
    return verificationLevel;
  }

  String accountType() {
    return accountType;
  }

  String email() {
    return email;
  }

  String phone() {
    return phone;
  }

  String pushToken() {
    return pushToken;
  }

  String status() {
    return status;
  }

  String blockSource() {
    return blockSource;
  }

  String blockReasonCode() {
    return blockReasonCode;
  }

  Instant blockedUntil() {
    return blockedUntil;
  }

  Optional<UUID> walletId() {
    return Optional.ofNullable(wallet).map(WalletEntity::id);
  }

  boolean isActive() {
    return "ACTIVE".equals(status);
  }

  boolean hasManualBlock() {
    return blocked && "MANUAL".equals(blockSource);
  }

  Optional<AccountRestriction> effectiveRestrictionAt(Instant now) {
    if (!blocked
        || blockedAt == null
        || blockedAt.isAfter(now)
        || (blockedUntil != null && !blockedUntil.isAfter(now))) {
      return Optional.empty();
    }
    return Optional.of(
        new AccountRestriction(blockSource, blockReasonCode, Optional.ofNullable(blockedUntil)));
  }

  LoginAccount loginAccount() {
    return new LoginAccount(id, passwordHash, verificationLevel, security());
  }

  AccountSecurity security() {
    return new AccountSecurity(accountType, status, blocked, blockedAt, blockedUntil);
  }
}
