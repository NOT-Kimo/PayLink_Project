package com.paylink.reconciliation.infrastructure;

import com.paylink.reconciliation.domain.SettlementImportResult;
import com.paylink.reconciliation.domain.SettlementReconciliationService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Nightly scan of the configured settlement directory; exposed as runOnce for fast tests. */
public final class SettlementReconciliationJob {

  private static final Logger log = LoggerFactory.getLogger(SettlementReconciliationJob.class);

  private final SettlementReconciliationService reconciliation;
  private final ReconciliationProperties properties;

  SettlementReconciliationJob(
      SettlementReconciliationService reconciliation, ReconciliationProperties properties) {
    this.reconciliation = reconciliation;
    this.properties = properties;
  }

  @Scheduled(cron = "${paylink.reconciliation.cron:0 0 1 * * *}", zone = "Africa/Cairo")
  public void runScheduled() {
    runOnce();
  }

  public void runOnce() {
    String configured = properties.settlementDir();
    if (configured == null || configured.isBlank()) {
      log.debug("Settlement directory is not configured; skipping reconciliation scan");
      return;
    }
    Path directory = Path.of(configured);
    if (!Files.isDirectory(directory)) {
      log.warn("Settlement directory {} does not exist; leaving Unknown payments held", directory);
      return;
    }
    List<Path> files;
    try (Stream<Path> entries = Files.list(directory)) {
      files =
          entries
              .filter(Files::isRegularFile)
              .filter(path -> path.getFileName().toString().endsWith(".csv"))
              .sorted(Comparator.comparing(path -> path.getFileName().toString()))
              .toList();
    } catch (IOException exception) {
      log.error("Could not scan settlement directory {}", directory, exception);
      return;
    }
    for (Path file : files) {
      try {
        SettlementImportResult result =
            reconciliation.importFile(file.getFileName().toString(), Files.readAllBytes(file));
        log.info(
            "Settlement file {} imported: fileId={} status={} errorCode={} new={}",
            file.getFileName(),
            result.fileId(),
            result.status(),
            result.errorCode(),
            result.newlyProcessed());
      } catch (IOException | RuntimeException exception) {
        log.error("Settlement import failed for {}", file, exception);
      }
    }
  }
}
