package com.paylink.notification.domain;

/** Result of one transport attempt. */
public record DeliveryResult(boolean delivered, String errorCode) {

  public static DeliveryResult sent() {
    return new DeliveryResult(true, null);
  }

  public static DeliveryResult failed(String errorCode) {
    return new DeliveryResult(false, errorCode);
  }
}
