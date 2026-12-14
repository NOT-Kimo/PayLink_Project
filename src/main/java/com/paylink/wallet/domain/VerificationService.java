package com.paylink.wallet.domain;

import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.api.VerificationResponse;
import com.paylink.wallet.domain.VerificationStore.VerificationResult;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VerificationService {

  private static final String DEMO_VERIFIED_MOCK_ID = "demo-verified-id";

  private final VerificationStore store;
  private final AuditPort audit;

  public VerificationService(VerificationStore store, AuditPort audit) {
    this.store = store;
    this.audit = audit;
  }

  @Transactional
  public VerificationResponse verify(
      UUID accountId, String mockId, Optional<String> correlationId) {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(correlationId);
    if (!DEMO_VERIFIED_MOCK_ID.equals(mockId)) {
      throw new InvalidMockIdentityException();
    }
    VerificationResult result = store.verifyBasicAccount(accountId);
    if (result == VerificationResult.ALREADY_VERIFIED) {
      throw new AlreadyVerifiedException();
    }
    if (result == VerificationResult.NOT_FOUND) {
      throw new AccountNotFoundException();
    }
    audit.append(
        new AuditEvent(
            "CUSTOMER",
            Optional.of(accountId),
            "ACCOUNT_VERIFIED",
            "ACCOUNT",
            accountId,
            Optional.empty(),
            Optional.of("Mock identity fixture"),
            correlationId,
            Map.of("verificationLevel", Map.of("old", "BASIC", "new", "VERIFIED")),
            Instant.now()));
    return new VerificationResponse(accountId, "VERIFIED");
  }

  public static class InvalidMockIdentityException extends RuntimeException {
    private InvalidMockIdentityException() {
      super("Invalid mock identity fixture");
    }
  }

  public static class AlreadyVerifiedException extends RuntimeException {
    private AlreadyVerifiedException() {
      super("Customer is already verified");
    }
  }

  public static class AccountNotFoundException extends RuntimeException {
    private AccountNotFoundException() {
      super("Account not found");
    }
  }
}
