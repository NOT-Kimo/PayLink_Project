package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Routes Payments' normalized requests to the configured per-biller adapter. */
@Component
@Primary
public final class BillerAdapterRegistry implements BillerPort {

  private final Map<String, BillerAdapter> adapters;

  public BillerAdapterRegistry(List<BillerAdapter> adapters) {
    Map<String, BillerAdapter> byCode = new LinkedHashMap<>();
    if (adapters != null) {
      for (BillerAdapter adapter : adapters) {
        String code = normalize(adapter.billerCode());
        if (code.isEmpty()) {
          throw new IllegalStateException("Biller adapter registered without a biller code");
        }
        if (byCode.putIfAbsent(code, adapter) != null) {
          throw new IllegalStateException("Multiple biller adapters registered for " + code);
        }
      }
    }
    this.adapters = Map.copyOf(byCode);
  }

  @Override
  public BillerInquiryResult inquire(BillerInquiry request) {
    Optional<BillerAdapter> adapter = find(request.billerCode());
    if (adapter.isEmpty()) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT,
          "BILLER_NOT_CONFIGURED",
          "No integration adapter is configured for this biller.");
    }
    return adapter.get().inquire(request);
  }

  @Override
  public BillerResult submit(BillerSubmission request) {
    Optional<BillerAdapter> adapter = find(request.billerCode());
    if (adapter.isEmpty()) {
      return notConfigured();
    }
    return adapter.get().submit(request);
  }

  @Override
  public BillerResult queryStatus(BillerStatusQuery request) {
    Optional<BillerAdapter> adapter = find(request.billerCode());
    if (adapter.isEmpty()) {
      return notConfigured();
    }
    return adapter.get().queryStatus(request);
  }

  private Optional<BillerAdapter> find(String billerCode) {
    return Optional.ofNullable(adapters.get(normalize(billerCode)));
  }

  private static String normalize(String billerCode) {
    return billerCode == null ? "" : billerCode.strip().toUpperCase(Locale.ROOT);
  }

  private static BillerResult notConfigured() {
    return BillerResult.noFinalResult(
        "BILLER_NOT_CONFIGURED", "No integration adapter is configured for this biller.");
  }
}
