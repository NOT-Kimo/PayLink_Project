package com.paylink.payment.api;

import java.time.Instant;
import java.util.UUID;

public record BillInquiryResponse(
    UUID quoteId,
    String billerCode,
    String serviceCode,
    String billerReference,
    String billAmount,
    String fee,
    String total,
    String currency,
    Instant expiresAt) {}
