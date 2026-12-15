package com.paylink.wallet.api;

import java.util.UUID;

public record TopUpResponse(UUID topUpId, String status, String amount) {}
