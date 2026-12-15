package com.paylink.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletStore {

  Optional<WalletView> findWalletByOwner(UUID accountId);

  TransactionPage findTransactions(UUID walletId, int page, int size);

  Optional<PostedTopUp> postTopUp(
      UUID topUpId,
      UUID initiatorAccountId,
      UUID targetAccountId,
      String method,
      BigDecimal amount);

  record WalletView(UUID walletId, String currency, BigDecimal available, BigDecimal held) {}

  record TransactionEntry(String reference, String type, String amount, Instant time) {}

  record TransactionPage(List<TransactionEntry> content, long totalElements) {}

  record PostedTopUp(UUID topUpId, UUID journalId) {}
}
