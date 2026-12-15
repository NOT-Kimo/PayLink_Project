package com.paylink.wallet.domain;

import com.paylink.wallet.api.WalletSummaryResponse;
import com.paylink.wallet.api.WalletTransactionPageResponse;
import com.paylink.wallet.domain.WalletStore.TransactionPage;
import com.paylink.wallet.domain.WalletStore.WalletView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerReader {

  private final WalletStore store;

  public LedgerReader(WalletStore store) {
    this.store = store;
  }

  @Transactional(readOnly = true)
  public WalletSummaryResponse wallet(UUID accountId) {
    Objects.requireNonNull(accountId);
    WalletView wallet = store.findWalletByOwner(accountId).orElseThrow(NoWalletException::new);
    return new WalletSummaryResponse(
        wallet.walletId(), wallet.currency(), money(wallet.available()), money(wallet.held()));
  }

  @Transactional(readOnly = true)
  public WalletTransactionPageResponse transactions(UUID accountId, int page, int size) {
    Objects.requireNonNull(accountId);
    WalletView wallet = store.findWalletByOwner(accountId).orElseThrow(NoWalletException::new);
    TransactionPage result = store.findTransactions(wallet.walletId(), page, size);
    return new WalletTransactionPageResponse(
        result.content().stream()
            .map(
                entry ->
                    new WalletTransactionPageResponse.WalletTransactionResponse(
                        entry.reference(), entry.type(), entry.amount(), entry.time()))
            .toList(),
        page,
        size,
        result.totalElements());
  }

  private static String money(BigDecimal amount) {
    return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  public static class NoWalletException extends RuntimeException {
    private NoWalletException() {
      super("Caller has no wallet");
    }
  }
}
