package com.paylink.wallet.api;

import java.util.UUID;

public record WalletSummaryResponse(
    UUID walletId, String currency, String available, String held) {}
