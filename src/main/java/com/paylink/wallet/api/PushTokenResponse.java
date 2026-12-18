package com.paylink.wallet.api;

import java.util.UUID;

public record PushTokenResponse(UUID accountId, boolean pushTokenRegistered) {}
