package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class K2ContractPresenceTest {

  @Test
  void publishesAuditAndIdempotencyContractsInWalletApi() {
    assertDoesNotThrow(
        () -> {
          Class<?> auditEvent = load("com.paylink.wallet.api.AuditEvent");
          Class<?> claimResult = load("com.paylink.wallet.api.ClaimResult");
          Class<?> financialSubject = load("com.paylink.wallet.api.FinancialSubject");
          Class<?> idempotencyPort = load("com.paylink.wallet.api.IdempotencyPort");
          Class<?> auditPort = load("com.paylink.wallet.api.AuditPort");
          Class<?> savedResponse = load("com.paylink.wallet.api.SavedResponse");

          assertNotNull(auditEvent);
          assertNotNull(claimResult);
          assertNotNull(financialSubject);
          assertNotNull(savedResponse);
          assertMethod(auditPort, "append", void.class, auditEvent);
          assertMethod(
              idempotencyPort,
              "claim",
              claimResult,
              UUID.class,
              String.class,
              String.class,
              String.class);
          assertMethod(
              idempotencyPort,
              "finish",
              void.class,
              UUID.class,
              savedResponse,
              Optional.class,
              financialSubject);
        });
  }

  private static Class<?> load(String name) throws ClassNotFoundException {
    return Class.forName(name);
  }

  private static void assertMethod(
      Class<?> type, String name, Class<?> returnType, Class<?>... parameterTypes) {
    Method method =
        assertDoesNotThrow(() -> type.getMethod(name, parameterTypes), "Missing " + name);
    assertEquals(returnType, method.getReturnType(), "Unexpected return type for " + name);
    Parameter[] parameters = method.getParameters();
    assertEquals(parameterTypes.length, parameters.length, "Unexpected parameters for " + name);
  }
}
