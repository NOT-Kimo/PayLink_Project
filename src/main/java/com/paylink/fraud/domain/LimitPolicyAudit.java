package com.paylink.fraud.domain;

import com.paylink.fraud.domain.LimitPolicyStore.State;
import java.util.UUID;

/** Audit trail for limit-policy changes, kept free of wallet audit types. */
public interface LimitPolicyAudit {

  record Change(
      UUID actorAccountId, String reason, String correlationId, State before, State after) {}

  void append(Change change);
}
