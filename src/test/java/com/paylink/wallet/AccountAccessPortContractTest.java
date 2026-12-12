package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountAccessPortContractTest {

  @Test
  void exposesTheDocumentedAccountAccessOperations() {
    Class<?> port =
        assertDoesNotThrow(
            () -> Class.forName("com.paylink.wallet.api.AccountAccessPort"),
            "AccountAccessPort must be available to other modules");

    assertOptionalResult(port, "findById", "com.paylink.wallet.api.AccountAccess");
    assertOptionalResult(port, "lockCustomer", "com.paylink.wallet.api.AccountAccess");
    assertOptionalResult(port, "findContact", "com.paylink.wallet.api.AccountContact");

    Method applyVelocityBlock =
        assertDoesNotThrow(
            () ->
                java.util.Arrays.stream(port.getMethods())
                    .filter(method -> method.getName().equals("applyVelocityBlock"))
                    .findFirst()
                    .orElseThrow(),
            "AccountAccessPort must expose applyVelocityBlock");
    Class<?>[] parameters = applyVelocityBlock.getParameterTypes();
    assertEquals(3, parameters.length);
    assertEquals(UUID.class, parameters[0]);
    assertEquals(Instant.class, parameters[1]);
    assertEquals("AuditContext", parameters[2].getSimpleName());
    assertEquals(void.class, applyVelocityBlock.getReturnType());
  }

  private void assertOptionalResult(Class<?> port, String methodName, String expectedType) {
    Method method =
        assertDoesNotThrow(
            () -> port.getMethod(methodName, UUID.class),
            "AccountAccessPort must expose " + methodName + "(UUID)");

    assertEquals(Optional.class, method.getReturnType());
    ParameterizedType returnType = (ParameterizedType) method.getGenericReturnType();
    assertEquals(expectedType, returnType.getActualTypeArguments()[0].getTypeName());
  }
}
