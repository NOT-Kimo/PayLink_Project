package com.paylink.events.api;

/**
 * Transactional outbox port. {@link #append(OutboxEvent)} writes a row in the caller's active
 * database transaction, so business state and the event row commit or roll back together.
 */
public interface OutboxPort {
  void append(OutboxEvent event);
}
