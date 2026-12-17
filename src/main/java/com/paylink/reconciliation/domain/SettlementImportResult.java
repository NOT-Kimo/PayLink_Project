package com.paylink.reconciliation.domain;

import java.util.UUID;

/** Outcome of importing one settlement file. */
public record SettlementImportResult(
    UUID fileId, SettlementFileStatus status, String errorCode, boolean newlyProcessed) {}
