package com.paylink.payment.api;

import java.util.Map;

public record BillInquiryRequest(
    String billerCode, String serviceCode, Map<String, String> inputs) {}
