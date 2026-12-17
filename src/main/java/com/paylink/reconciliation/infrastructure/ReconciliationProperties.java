package com.paylink.reconciliation.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration for the settlement import source. */
@ConfigurationProperties(prefix = "paylink.reconciliation")
public record ReconciliationProperties(@DefaultValue("") String settlementDir) {}
