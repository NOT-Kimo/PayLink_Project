package com.paylink.wallet.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "ledger_accounts")
class LedgerAccountEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "wallet_id")
  private WalletEntity wallet;

  @Column(nullable = false, length = 100)
  private String code;

  @Column(name = "account_kind", nullable = false, length = 32)
  private String accountKind;

  @Column(name = "normal_side", nullable = false, length = 6)
  private String normalSide;

  protected LedgerAccountEntity() {}

  LedgerAccountEntity(WalletEntity wallet, String accountKind) {
    this.wallet = wallet;
    this.accountKind = accountKind;
    this.code = accountKind + ":" + wallet.id();
    this.normalSide = "CREDIT";
  }
}
