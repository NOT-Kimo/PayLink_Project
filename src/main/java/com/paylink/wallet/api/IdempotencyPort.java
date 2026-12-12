package com.paylink.wallet.api;

import java.util.Optional;
import java.util.UUID;

public interface IdempotencyPort {

  ClaimResult claim(UUID initiatorAccountId, String operation, String key, String requestHash);

  void finish(UUID claimId, SavedResponse response, Optional<FinancialSubject> subject);
}
