package com.paylink.payment.api;

public record PaymentAdmissionResponse(
    String reference, String status, String billAmount, String fee, String total) {}
