package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.BillInquiryStore;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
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

  @Override
  @Transactional(readOnly = true)
  public Optional<BillInquiry> findQuoted(UUID id) {
    List<BillInquiry> rows =
        jdbc.query(
            """
            SELECT id, customer_account_id, initiated_by_account_id, service_id,
                   input_values::text AS input_values, biller_reference,
                   bill_amount, fee_amount, total_amount, expires_at, created_at
            FROM bill_inquiries
            WHERE id = ? AND status = 'QUOTED'
            """,
            (rs, rowNum) ->
                new BillInquiry(
                    rs.getObject("id", UUID.class),
                    rs.getObject("customer_account_id", UUID.class),
                    rs.getObject("initiated_by_account_id", UUID.class),
                    rs.getObject("service_id", UUID.class),
                    readInputs(rs.getString("input_values")),
                    rs.getString("biller_reference"),
                    rs.getBigDecimal("bill_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("fee_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("total_amount").setScale(2, RoundingMode.HALF_UP),
                    ((Timestamp) rs.getObject("expires_at")).toInstant(),
                    ((Timestamp) rs.getObject("created_at")).toInstant()),
            id);
    return rows.stream().findFirst();
  }

  private Map<String, String> readInputs(String inputValues) {
    Map<String, String> inputs = new LinkedHashMap<>();
    JsonNode node = json.readTree(inputValues);
    node.propertyNames().forEach(name -> inputs.put(name, node.get(name).asString()));
    return inputs;
  }
}
