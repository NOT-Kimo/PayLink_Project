package com.paylink.payment.api;

import java.util.Map;
import java.util.UUID;

public record BillInquiryRequest(
    String billerCode, String serviceCode, Map<String, String> inputs, UUID customerId) {}
