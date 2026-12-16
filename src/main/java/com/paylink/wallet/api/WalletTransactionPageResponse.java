package com.paylink.wallet.api;

import java.time.Instant;
import java.util.List;

public record WalletTransactionPageResponse(
    List<WalletTransactionResponse> content, int page, int size, long totalElements) {

  public record WalletTransactionResponse(
      String reference, String type, String amount, Instant time) {}
}
