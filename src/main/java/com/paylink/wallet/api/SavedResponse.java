package com.paylink.wallet.api;

import java.util.Objects;

public record SavedResponse(int status, String body) {

  public SavedResponse {
    if (status < 100 || status > 599) {
      throw new IllegalArgumentException("HTTP status must be between 100 and 599");
    }
    Objects.requireNonNull(body);
  }
}
