package com.paylink.payment.api;

public record PaymentStatusResponse(
    String reference,
    String status,
    String billAmount,
    String fee,
    String total,
    String currency,
    String failureCode,
    String reason) {}
