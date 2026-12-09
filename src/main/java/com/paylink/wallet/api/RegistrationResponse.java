package com.paylink.wallet.api;

import java.util.UUID;

public record RegistrationResponse(UUID accountId, UUID walletId, String verificationLevel) {}
