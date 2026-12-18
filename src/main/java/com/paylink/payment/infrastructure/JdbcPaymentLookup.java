package com.paylink.payment.infrastructure;

import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentSnapshot;
import com.paylink.payment.domain.PaymentStateMachine;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Read-only settlement lookup over the payments table. A payment belongs to a settlement date when
 * the moment it was finalized — or, while it is not finalized yet (for example still {@code
 * Unknown}), the moment it was created — falls on that UTC day.
 */
class JdbcPaymentLookup implements PaymentLookupPort {

  // Team decision 9 fixes the settlement currency to EGP, and payments carry
  // no currency column, so snapshots always report EGP.
  private static final String SETTLEMENT_CURRENCY = "EGP";

  private final JdbcTemplate jdbc;

  JdbcPaymentLookup(JdbcTemplate jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
  }

  @Override
  public List<PaymentSnapshot> listForSettlement(String billerCode, LocalDate settlementDate) {
    Objects.requireNonNull(billerCode, "billerCode");
    Objects.requireNonNull(settlementDate, "settlementDate");
    Timestamp dayStart = Timestamp.from(settlementDate.atStartOfDay(ZoneOffset.UTC).toInstant());
    Timestamp nextDayStart =
        Timestamp.from(settlementDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    return jdbc.query(
        """
        SELECT p.id, p.reference, p.biller_reference, p.bill_amount, p.status
        FROM payments p
        JOIN biller_services s ON s.id = p.service_id
        JOIN billers b ON b.id = s.biller_id
        WHERE b.code = ?
          AND COALESCE(p.finalized_at, p.created_at) >= ?
          AND COALESCE(p.finalized_at, p.created_at) < ?
        ORDER BY COALESCE(p.finalized_at, p.created_at), p.reference
        """,
        (rs, rowNum) ->
            new PaymentSnapshot(
                rs.getObject("id", java.util.UUID.class),
                rs.getString("reference"),
                rs.getString("biller_reference"),
                rs.getBigDecimal("bill_amount"),
                SETTLEMENT_CURRENCY,
                PaymentStateMachine.fromStored(rs.getString("status"))),
        billerCode.strip().toUpperCase(Locale.ROOT),
        dayStart,
        nextDayStart);
  }
}
