package com.paylink.wallet.api;

import java.util.List;

public interface AuditQueryPort {

  List<AuditRecord> search(AuditSearch search);
}
