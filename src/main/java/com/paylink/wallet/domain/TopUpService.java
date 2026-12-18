package com.paylink.wallet.domain;

import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.api.ClaimResult;
import com.paylink.wallet.api.FinancialSubject;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.SavedResponse;
import com.paylink.wallet.api.TopUpResponse;
import com.paylink.wallet.domain.WalletStore.PostedTopUp;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class TopUpService {

  private static final String CARD_OPERATION = "CARD_TOPUP";
  private static final String AGENT_CASH_OPERATION = "AGENT_CASH_TOPUP";
  private static final String APPROVED_TOKEN = "demo-approved";
  private static final String DECLINED_TOKEN = "demo-declined";

  private final WalletStore store;
  private final IdempotencyPort idempotency;
  private final AuditPort audit;
  private final ObjectMapper json;

  public TopUpService(
      WalletStore store, IdempotencyPort idempotency, AuditPort audit, ObjectMapper json) {
    this.store = store;
    this.idempotency = idempotency;
    this.audit = audit;
    this.json = json;
  }

  @Transactional
  public TopUpOutcome cardTopUp(
      UUID accountId,
      String amountText,
      String paymentToken,
      String idempotencyKey,
      Optional<String> correlationId) {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(idempotencyKey);
    Objects.requireNonNull(correlationId);
    BigDecimal amount = parseAmount(amountText);
    if (!APPROVED_TOKEN.equals(paymentToken) && !DECLINED_TOKEN.equals(paymentToken)) {
      throw new InvalidTopUpInputException("Invalid payment token");
    }
    String hash =
        sha256(
            CARD_OPERATION + "|" + accountId + "|" + amount.toPlainString() + "|" + paymentToken);
    ClaimResult claim = idempotency.claim(accountId, CARD_OPERATION, idempotencyKey, hash);
    if (claim.status() == ClaimResult.Status.CONFLICT) {
      return conflictOutcome();
    }
    if (claim.status() == ClaimResult.Status.IN_PROGRESS) {
      return inProgressOutcome();
    }
    if (claim.status() == ClaimResult.Status.REPLAY) {
      SavedResponse saved = claim.response().orElseThrow();
      return new TopUpOutcome(saved.status(), saved.body());
    }
    UUID claimId = claim.claimId().orElseThrow();
    if (DECLINED_TOKEN.equals(paymentToken)) {
      String body =
          json.writeValueAsString(
              Map.of("code", "TOPUP_DECLINED", "message", "The card payment was declined"));
      idempotency.finish(claimId, new SavedResponse(422, body), Optional.empty());
      return new TopUpOutcome(422, body);
    }
    UUID topUpId = UUID.randomUUID();
    PostedTopUp posted =
        store
            .postTopUp(topUpId, accountId, accountId, "CARD", amount)
            .orElseThrow(AccountNotFoundException::new);
    audit.append(
        topUpEvent(
            "CUSTOMER",
            accountId,
            topUpId,
            posted.journalId(),
            "Card top-up",
            correlationId,
            amount,
            "CARD"));
    return finishCreated(claimId, topUpId, amount);
  }

  @Transactional
  public TopUpOutcome agentCashTopUp(
      UUID agentAccountId,
      UUID targetAccountId,
      String amountText,
      String idempotencyKey,
      Optional<String> correlationId) {
    Objects.requireNonNull(agentAccountId);
    Objects.requireNonNull(targetAccountId);
    Objects.requireNonNull(idempotencyKey);
    Objects.requireNonNull(correlationId);
    BigDecimal amount = parseAmount(amountText);
    String hash =
        sha256(
            AGENT_CASH_OPERATION
                + "|"
                + agentAccountId
                + "|"
                + targetAccountId
                + "|"
                + amount.toPlainString());
    ClaimResult claim =
        idempotency.claim(agentAccountId, AGENT_CASH_OPERATION, idempotencyKey, hash);
    if (claim.status() == ClaimResult.Status.CONFLICT) {
      return conflictOutcome();
    }
    if (claim.status() == ClaimResult.Status.IN_PROGRESS) {
      return inProgressOutcome();
    }
    if (claim.status() == ClaimResult.Status.REPLAY) {
      SavedResponse saved = claim.response().orElseThrow();
      return new TopUpOutcome(saved.status(), saved.body());
    }
    UUID claimId = claim.claimId().orElseThrow();
    UUID topUpId = UUID.randomUUID();
    PostedTopUp posted =
        store
            .postTopUp(topUpId, agentAccountId, targetAccountId, "CASH", amount)
            .orElseThrow(AccountNotFoundException::new);
    audit.append(
        topUpEvent(
            "AGENT",
            agentAccountId,
            topUpId,
            posted.journalId(),
            "Agent cash top-up",
            correlationId,
            amount,
            "CASH"));
    return finishCreated(claimId, topUpId, amount);
  }

  private TopUpOutcome finishCreated(UUID claimId, UUID topUpId, BigDecimal amount) {
    TopUpResponse response =
        new TopUpResponse(
            topUpId, "COMPLETED", amount.setScale(2, RoundingMode.HALF_UP).toPlainString());
    String body = json.writeValueAsString(response);
    idempotency.finish(
        claimId, new SavedResponse(201, body), Optional.of(new FinancialSubject("TOPUP", topUpId)));
    return new TopUpOutcome(201, body);
  }

  private TopUpOutcome conflictOutcome() {
    String body =
        json.writeValueAsString(
            Map.of(
                "code",
                "IDEMPOTENCY_CONFLICT",
                "message",
                "This idempotency key was already used for a different request."));
    return new TopUpOutcome(409, body);
  }

  private TopUpOutcome inProgressOutcome() {
    String body =
        json.writeValueAsString(
            Map.of(
                "code",
                "IDEMPOTENCY_IN_PROGRESS",
                "message",
                "This idempotency key is still being processed."));
    return new TopUpOutcome(409, body);
  }

  private static AuditEvent topUpEvent(
      String actorType,
      UUID actorAccountId,
      UUID topUpId,
      UUID journalId,
      String reason,
      Optional<String> correlationId,
      BigDecimal amount,
      String method) {
    return new AuditEvent(
        actorType,
        Optional.of(actorAccountId),
        "TOPUP_COMPLETED",
        "WALLET_TOPUP",
        topUpId,
        Optional.of(journalId),
        Optional.of(reason),
        correlationId,
        Map.of(
            "amount", amount.setScale(2, RoundingMode.HALF_UP).toPlainString(), "method", method),
        Instant.now());
  }

  private static BigDecimal parseAmount(String amountText) {
    if (amountText == null || amountText.isBlank()) {
      throw new InvalidTopUpInputException("Invalid amount");
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(amountText.strip());
    } catch (NumberFormatException exception) {
      throw new InvalidTopUpInputException("Invalid amount");
    }
    if (amount.stripTrailingZeros().scale() > 2 || amount.signum() <= 0) {
      throw new InvalidTopUpInputException("Invalid amount");
    }
    return amount.setScale(2, RoundingMode.HALF_UP);
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 unavailable", exception);
    }
  }

  public record TopUpOutcome(int status, String body) {}

  public static class InvalidTopUpInputException extends RuntimeException {
    private InvalidTopUpInputException(String message) {
      super(message);
    }
  }

  public static class AccountNotFoundException extends RuntimeException {
    private AccountNotFoundException() {
      super("Account not found");
    }
  }
}
