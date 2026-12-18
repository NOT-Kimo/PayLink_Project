package com.paylink.payment.infrastructure;

import com.paylink.payment.api.PaymentUsagePort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Reads prior payment usage for fraud checks from the V7 {@code payments} table. */
@Repository
class JdbcPaymentUsagePort implements PaymentUsagePort {

  private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

  private final JdbcTemplate jdbc;

  JdbcPaymentUsagePort(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public UsageSnapshot usageFor(
      UUID customerId, LocalDate cairoDay, Instant windowStart, Instant windowEnd) {
    Objects.requireNonNull(customerId, "customerId");
    Objects.requireNonNull(cairoDay, "cairoDay");
    Objects.requireNonNull(windowStart, "windowStart");
    Objects.requireNonNull(windowEnd, "windowEnd");
    Instant dayStart = cairoDay.atStartOfDay(CAIRO).toInstant();
    Instant nextDayStart = cairoDay.plusDays(1).atStartOfDay(CAIRO).toInstant();
    BigDecimal usedBillPrincipal =
        jdbc.queryForObject(
            """
            SELECT COALESCE(SUM(bill_amount), 0)
            FROM payments
            WHERE customer_account_id = ?
              AND status IN ('FundsHeld', 'SentToBiller', 'Unknown', 'Completed')
              AND created_at >= ?
              AND created_at < ?
            """,
            BigDecimal.class,
            customerId,
            Timestamp.from(dayStart),
            Timestamp.from(nextDayStart));
    Long attempts =
        jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM payments
            WHERE customer_account_id = ?
              AND created_at >= ?
              AND created_at <= ?
            """,
            Long.class,
            customerId,
            Timestamp.from(windowStart),
            Timestamp.from(windowEnd));
    return new UsageSnapshot(
        (usedBillPrincipal == null ? BigDecimal.ZERO : usedBillPrincipal)
            .setScale(2, RoundingMode.HALF_UP),
        Math.toIntExact(attempts == null ? 0 : attempts));
  }
}
