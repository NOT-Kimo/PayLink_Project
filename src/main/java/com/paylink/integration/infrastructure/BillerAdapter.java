package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerPort;

public interface BillerAdapter extends BillerPort {

  /** Catalog biller code this adapter serves, or its configured integration key. */
  String billerCode();
}
