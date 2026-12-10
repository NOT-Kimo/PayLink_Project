package com.paylink.wallet.infrastructure;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "wallets")
class WalletEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @OneToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "owner_account_id", nullable = false, unique = true)
  private AccountEntity owner;

  protected WalletEntity() {}

  WalletEntity(AccountEntity owner) {
    this.owner = owner;
  }

  UUID id() {
    return id;
  }
}
