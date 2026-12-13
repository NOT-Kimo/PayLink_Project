package com.paylink.wallet.domain;

import com.paylink.wallet.api.AccountRestriction;
import java.util.Optional;
import java.util.UUID;

public interface AccountRestrictionStore {

  Optional<RestrictionOutcome> block(UUID accountId, UUID actorAccountId, String reason);

  Optional<RestrictionOutcome> unblock(UUID accountId, UUID actorAccountId, String reason);

  record RestrictionOutcome(
      String oldSource, boolean changed, Optional<AccountRestriction> newRestriction) {}
}
