package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.BillInquiryStore;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
class JpaBillInquiryStore implements BillInquiryStore {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JpaBillInquiryStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  @Transactional
  public void saveQuoted(BillInquiry inquiry) {
    jdbc.update(
        """
        INSERT INTO bill_inquiries (id, customer_account_id, initiated_by_account_id, service_id,
            input_values, status, biller_reference, bill_amount, fee_amount, total_amount,
            expires_at, created_at)
        VALUES (?, ?, ?, ?, ?::jsonb, 'QUOTED', ?, ?, ?, ?, ?, ?)
        """,
        inquiry.id(),
        inquiry.customerAccountId(),
        inquiry.initiatedByAccountId(),
        inquiry.serviceId(),
        json.writeValueAsString(inquiry.inputValues()),
        inquiry.billerReference(),
        inquiry.billAmount(),
        inquiry.feeAmount(),
        inquiry.totalAmount(),
        OffsetDateTime.ofInstant(inquiry.expiresAt(), ZoneOffset.UTC),
        OffsetDateTime.ofInstant(inquiry.createdAt(), ZoneOffset.UTC));
  }
}
