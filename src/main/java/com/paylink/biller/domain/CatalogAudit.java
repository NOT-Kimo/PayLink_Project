package com.paylink.biller.domain;

import com.paylink.biller.domain.CatalogStore.CatalogEntry;
import java.util.UUID;

public interface CatalogAudit {

  void append(Change change);

  record Actor(UUID accountId, String reason, String correlationId) {}

  enum Action {
    BILLER_CREATED,
    BILLER_UPDATED,
    SERVICE_CREATED,
    SERVICE_UPDATED
  }

  record Change(Actor actor, Action action, CatalogEntry before, CatalogEntry after) {}
}
