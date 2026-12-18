package com.paylink.reconciliation.infrastructure;

import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementReportReader;
import com.paylink.reconciliation.domain.SettlementStore;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** PostgreSQL store and Support report reader for reconciliation tables. */
final class JdbcSettlementStore implements SettlementStore, SettlementReportReader {

  private static final String FILE_COLUMNS =
      "id, biller_id, file_name, content_hash, settlement_date, status, error_code, "
          + "received_at, processed_at";

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JdbcSettlementStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public Optional<StoredFile> findFile(UUID billerId, String contentHash) {
    return jdbc
        .query(
            "SELECT "
                + FILE_COLUMNS
                + " FROM settlement_files WHERE biller_id = ? AND content_hash = ?",
            (rs, row) -> storedFile(rs),
            billerId,
            contentHash)
        .stream()
        .findFirst();
  }

  @Override
  public Optional<StoredFile> findFileById(UUID fileId) {
    return jdbc
        .query(
            "SELECT " + FILE_COLUMNS + " FROM settlement_files WHERE id = ?",
            (rs, row) -> storedFile(rs),
            fileId)
        .stream()
        .findFirst();
  }

  @Override
  public boolean hasProcessedFileForDifferentHash(
      UUID billerId, LocalDate settlementDate, String contentHash) {
    Integer count =
        jdbc.queryForObject(
            """
            SELECT count(*) FROM settlement_files
            WHERE biller_id = ? AND settlement_date = ? AND status = 'PROCESSED'
              AND content_hash <> ?
            """,
            Integer.class,
            billerId,
            Date.valueOf(settlementDate),
            contentHash);
    return count != null && count > 0;
  }

  @Override
  public void insertFile(StoredFile file) {
    jdbc.update(
        """
        INSERT INTO settlement_files (
            id, biller_id, file_name, content_hash, settlement_date, status,
            error_code, received_at, processed_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        ps -> {
          ps.setObject(1, file.id());
          ps.setObject(2, file.billerId());
          ps.setString(3, file.fileName());
          ps.setString(4, file.contentHash());
          ps.setDate(5, Date.valueOf(file.settlementDate()));
          ps.setString(6, file.status().name());
          setString(ps, 7, file.errorCode());
          ps.setObject(8, file.receivedAt().atOffset(ZoneOffset.UTC));
          if (file.processedAt() == null) {
            ps.setNull(9, Types.TIMESTAMP_WITH_TIMEZONE);
          } else {
            ps.setObject(9, file.processedAt().atOffset(ZoneOffset.UTC));
          }
        });
  }

  @Override
  public void insertRecord(NewRecord record) {
    jdbc.update(
        """
        INSERT INTO settlement_records (
            id, settlement_file_id, payment_id, row_number, payment_reference,
            biller_reference, amount, external_status, normalized_status, normalized_data)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
        """,
        ps -> {
          ps.setObject(1, record.id());
          ps.setObject(2, record.settlementFileId());
          setUuid(ps, 3, record.paymentId());
          ps.setInt(4, record.rowNumber());
          ps.setString(5, record.paymentReference());
          setString(ps, 6, record.billerReference());
          ps.setBigDecimal(7, record.amount());
          ps.setString(8, record.externalStatus());
          ps.setString(9, record.normalizedStatus().name());
          ps.setString(10, json.writeValueAsString(record.normalizedData()));
        });
  }

  @Override
  public void insertDiscrepancy(NewDiscrepancy discrepancy) {
    jdbc.update(
        """
        INSERT INTO reconciliation_discrepancies (
            id, settlement_file_id, settlement_record_id, payment_id,
            payment_reference_snapshot, biller_reference_snapshot, discrepancy_type,
            local_status_snapshot, biller_status_snapshot, local_amount_snapshot,
            biller_amount_snapshot, status, detected_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        ps -> {
          ps.setObject(1, discrepancy.id());
          ps.setObject(2, discrepancy.settlementFileId());
          setUuid(ps, 3, discrepancy.settlementRecordId());
          setUuid(ps, 4, discrepancy.paymentId());
          setString(ps, 5, discrepancy.paymentReference());
          setString(ps, 6, discrepancy.billerReference());
          ps.setString(7, discrepancy.discrepancyType());
          setString(ps, 8, discrepancy.localStatus());
          setString(ps, 9, discrepancy.billerStatus());
          if (discrepancy.localAmount() == null) {
            ps.setNull(10, Types.NUMERIC);
          } else {
            ps.setBigDecimal(10, discrepancy.localAmount());
          }
          if (discrepancy.billerAmount() == null) {
            ps.setNull(11, Types.NUMERIC);
          } else {
            ps.setBigDecimal(11, discrepancy.billerAmount());
          }
          ps.setString(12, discrepancy.status());
          ps.setObject(13, discrepancy.detectedAt().atOffset(ZoneOffset.UTC));
        });
  }

  @Override
  public List<SettlementReportView> findReports(
      String billerCode, LocalDate settlementDate, int page, int size) {
    List<FileRow> files =
        jdbc.query(
            """
            SELECT f.id, b.code AS biller_code, f.settlement_date, f.file_name, f.status,
                   f.error_code, f.received_at, f.processed_at
            FROM settlement_files f
            JOIN billers b ON b.id = f.biller_id
            WHERE upper(b.code) = upper(?) AND f.settlement_date = ?
            ORDER BY f.received_at DESC, f.id DESC
            LIMIT ? OFFSET ?
            """,
            (rs, row) ->
                new FileRow(
                    rs.getObject("id", UUID.class),
                    rs.getString("biller_code"),
                    rs.getObject("settlement_date", LocalDate.class),
                    rs.getString("file_name"),
                    rs.getString("status"),
                    rs.getString("error_code"),
                    instant(rs, "received_at"),
                    instant(rs, "processed_at")),
            billerCode,
            Date.valueOf(settlementDate),
            size,
            page * size);
    return files.stream().map(this::reportView).toList();
  }

  @Override
  public long countReports(String billerCode, LocalDate settlementDate) {
    Long count =
        jdbc.queryForObject(
            """
            SELECT count(*) FROM settlement_files f
            JOIN billers b ON b.id = f.biller_id
            WHERE upper(b.code) = upper(?) AND f.settlement_date = ?
            """,
            Long.class,
            billerCode,
            Date.valueOf(settlementDate));
    return count == null ? 0 : count;
  }

  private SettlementReportView reportView(FileRow file) {
    int recordCount =
        count("SELECT count(*) FROM settlement_records WHERE settlement_file_id = ?", file.id());
    int matchedCount =
        count(
            """
            SELECT count(*) FROM settlement_records record
            WHERE record.settlement_file_id = ? AND record.payment_id IS NOT NULL
              AND NOT EXISTS (
                SELECT 1 FROM reconciliation_discrepancies discrepancy
                WHERE discrepancy.settlement_record_id = record.id)
            """,
            file.id());
    List<DiscrepancyView> discrepancies =
        jdbc.query(
            """
            SELECT id, discrepancy_type, status, payment_reference_snapshot,
                   biller_reference_snapshot, local_status_snapshot, biller_status_snapshot,
                   local_amount_snapshot, biller_amount_snapshot, detected_at
            FROM reconciliation_discrepancies
            WHERE settlement_file_id = ?
            ORDER BY detected_at, id
            """,
            (rs, row) ->
                new DiscrepancyView(
                    rs.getObject("id", UUID.class),
                    rs.getString("discrepancy_type"),
                    rs.getString("status"),
                    rs.getString("payment_reference_snapshot"),
                    rs.getString("biller_reference_snapshot"),
                    rs.getString("local_status_snapshot"),
                    rs.getString("biller_status_snapshot"),
                    rs.getBigDecimal("local_amount_snapshot"),
                    rs.getBigDecimal("biller_amount_snapshot"),
                    instant(rs, "detected_at")),
            file.id());
    return new SettlementReportView(
        file.id(),
        file.billerCode(),
        file.settlementDate(),
        file.fileName(),
        file.status(),
        file.errorCode(),
        file.receivedAt(),
        file.processedAt(),
        recordCount,
        matchedCount,
        discrepancies.size(),
        discrepancies);
  }

  private int count(String sql, UUID fileId) {
    Integer count = jdbc.queryForObject(sql, Integer.class, fileId);
    return count == null ? 0 : count;
  }

  private static StoredFile storedFile(ResultSet rs) throws SQLException {
    return new StoredFile(
        rs.getObject("id", UUID.class),
        rs.getObject("biller_id", UUID.class),
        rs.getString("file_name"),
        rs.getString("content_hash"),
        rs.getObject("settlement_date", LocalDate.class),
        SettlementFileStatus.valueOf(rs.getString("status")),
        rs.getString("error_code"),
        instant(rs, "received_at"),
        instant(rs, "processed_at"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private static void setUuid(PreparedStatement ps, int index, UUID value) throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.OTHER);
    } else {
      ps.setObject(index, value);
    }
  }

  private static void setString(PreparedStatement ps, int index, String value) throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.VARCHAR);
    } else {
      ps.setString(index, value);
    }
  }

  private record FileRow(
      UUID id,
      String billerCode,
      LocalDate settlementDate,
      String fileName,
      String status,
      String errorCode,
      Instant receivedAt,
      Instant processedAt) {}
}
