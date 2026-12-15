package com.paylink.wallet.api;

import jakarta.validation.constraints.NotBlank;

public record AgentCashTopUpRequest(@NotBlank String amount) {}
