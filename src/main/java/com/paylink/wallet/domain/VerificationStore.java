package com.paylink.wallet.domain;

import java.util.UUID;

public interface VerificationStore {

  VerificationResult verifyBasicAccount(UUID accountId);

  enum VerificationResult {
    VERIFIED,
    ALREADY_VERIFIED,
    NOT_FOUND
  }
}
