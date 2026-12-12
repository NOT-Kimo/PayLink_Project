package com.paylink.wallet.api;

import java.util.UUID;

public record VerificationResponse(UUID accountId, String verificationLevel) {}
