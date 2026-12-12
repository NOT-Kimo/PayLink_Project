package com.paylink.wallet.api;

public interface AuditPort {

  void append(AuditEvent event);
}
