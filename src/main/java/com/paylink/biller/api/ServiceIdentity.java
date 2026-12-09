package com.paylink.biller.api;

import java.math.BigDecimal;
import java.util.UUID;

public record ServiceIdentity(
    UUID billerId,
    UUID serviceId,
    String billerCode,
    String serviceCode,
    BigDecimal minAmount,
    BigDecimal maxAmount) {}
