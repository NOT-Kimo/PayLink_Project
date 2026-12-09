package com.paylink.wallet.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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

  @Column(name = "verification_level", nullable = false, length = 16)
  private String verificationLevel;

  protected AccountEntity() {}

  static AccountEntity customer(
      String displayName, String email, String phone, String passwordHash) {
    AccountEntity account = new AccountEntity();
    account.accountType = "CUSTOMER";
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
}
