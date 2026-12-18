package com.paylink.notification.infrastructure;

import com.paylink.notification.api.NotificationReadPort;
import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationStatus;
import com.paylink.notification.domain.NotificationStore;
import com.paylink.notification.domain.RenderedNotification;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists notifications and exposes the Support read model. */
public class JpaNotificationStore implements NotificationStore, NotificationReadPort {
  private static final String SELECT =
      """
      SELECT event_key, recipient_account_id, template_code, payment_reference, channel,
             destination, rendered_subject, rendered_body, status, retry_count,
             next_attempt_at, last_attempt_at, sent_at, last_error_code
      FROM notifications
      """;
  private static final String INSERT =
      """
      INSERT INTO notifications (
          event_key, recipient_account_id, template_code, payment_reference, channel,
          destination, rendered_subject, rendered_body, status, retry_count,
          next_attempt_at, last_attempt_at, last_error_code, sent_at)
      VALUES (
          :eventKey, :recipient, :templateCode, :paymentReference, :channel,
          :destination, :subject, :body, :status, :retryCount,
          :nextAttemptAt, :lastAttemptAt, :lastErrorCode, :sentAt)
      ON CONFLICT (event_key, recipient_account_id, channel) DO NOTHING
      """;
  private static final String UPDATE =
      """
      UPDATE notifications
      SET status = :status, retry_count = :retryCount, next_attempt_at = :nextAttemptAt,
          last_attempt_at = :lastAttemptAt, last_error_code = :lastErrorCode, sent_at = :sentAt
      WHERE event_key = :eventKey AND recipient_account_id = :recipient AND channel = :channel
      """;

  private final EntityManager entityManager;

  JpaNotificationStore(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public Optional<Notification> find(
      String eventKey, UUID recipientAccountId, NotificationChannel channel) {
    return query(
            SELECT
                + " WHERE event_key=:eventKey AND recipient_account_id=:recipient AND channel=:channel")
        .setParameter("eventKey", eventKey)
        .setParameter("recipient", recipientAccountId)
        .setParameter("channel", channel.name())
        .getResultList()
        .stream()
        .findFirst()
        .map(JpaNotificationStore::notification);
  }

  @Override
  public List<Notification> findUnfinished(Instant now) {
    return query(
            SELECT
                + " WHERE status IN ('PENDING', 'RETRY_PENDING')"
                + " AND (next_attempt_at IS NULL OR next_attempt_at <= :now)"
                + " ORDER BY created_at, id")
        .setParameter("now", now)
        .getResultList()
        .stream()
        .map(JpaNotificationStore::notification)
        .toList();
  }

  @Override
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public boolean create(Notification notification) {
    return session()
            .createNativeMutationQuery(INSERT)
            .setParameter("eventKey", notification.eventKey())
            .setParameter("recipient", notification.recipientAccountId())
            .setParameter("templateCode", notification.templateCode())
            .setParameter("paymentReference", notification.paymentReference(), String.class)
            .setParameter("channel", notification.channel().name())
            .setParameter("destination", notification.destination())
            .setParameter("subject", notification.content().subject(), String.class)
            .setParameter("body", notification.content().body())
            .setParameter("status", notification.status().name())
            .setParameter("retryCount", notification.retryCount())
            .setParameter("nextAttemptAt", notification.nextAttemptAt(), Instant.class)
            .setParameter("lastAttemptAt", notification.lastAttemptAt(), Instant.class)
            .setParameter("lastErrorCode", notification.lastErrorCode(), String.class)
            .setParameter("sentAt", notification.sentAt(), Instant.class)
            .executeUpdate()
        == 1;
  }

  @Override
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void update(Notification notification) {
    session()
        .createNativeMutationQuery(UPDATE)
        .setParameter("eventKey", notification.eventKey())
        .setParameter("recipient", notification.recipientAccountId())
        .setParameter("channel", notification.channel().name())
        .setParameter("status", notification.status().name())
        .setParameter("retryCount", notification.retryCount())
        .setParameter("nextAttemptAt", notification.nextAttemptAt(), Instant.class)
        .setParameter("lastAttemptAt", notification.lastAttemptAt(), Instant.class)
        .setParameter("lastErrorCode", notification.lastErrorCode(), String.class)
        .setParameter("sentAt", notification.sentAt(), Instant.class)
        .executeUpdate();
  }

  @Override
  public List<NotificationSummary> byPayment(String paymentReference) {
    return session()
        .createNativeQuery(
            """
            SELECT channel, status, retry_count, created_at, last_attempt_at, sent_at
            FROM notifications
            WHERE payment_reference = :reference
            ORDER BY created_at, channel
            """,
            Tuple.class)
        .setParameter("reference", paymentReference)
        .getResultList()
        .stream()
        .map(JpaNotificationStore::summary)
        .toList();
  }

  private NativeQuery<Tuple> query(String sql) {
    return session().createNativeQuery(sql, Tuple.class);
  }

  private static Notification notification(Tuple row) {
    return new Notification(
        row.get("event_key", String.class),
        row.get("recipient_account_id", UUID.class),
        row.get("template_code", String.class),
        row.get("payment_reference", String.class),
        NotificationChannel.valueOf(row.get("channel", String.class)),
        row.get("destination", String.class),
        new RenderedNotification(
            row.get("rendered_subject", String.class), row.get("rendered_body", String.class)),
        NotificationStatus.valueOf(row.get("status", String.class)),
        row.get("retry_count", Integer.class),
        instant(row, "next_attempt_at"),
        instant(row, "last_attempt_at"),
        instant(row, "sent_at"),
        row.get("last_error_code", String.class));
  }

  private static NotificationSummary summary(Tuple row) {
    return new NotificationSummary(
        NotificationChannel.valueOf(row.get("channel", String.class)),
        NotificationStatus.valueOf(row.get("status", String.class)),
        row.get("retry_count", Integer.class),
        instant(row, "created_at"),
        instant(row, "last_attempt_at"),
        instant(row, "sent_at"));
  }

  private static @Nullable Instant instant(Tuple row, String column) {
    Object timestamp = row.get(column);
    return switch (timestamp) {
      case null -> null;
      case Instant value -> value;
      case OffsetDateTime value -> value.toInstant();
      case Timestamp value -> value.toInstant();
      default -> throw new IllegalStateException("Unsupported database timestamp type");
    };
  }

  private Session session() {
    return entityManager.unwrap(Session.class);
  }
}
