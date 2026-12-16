package com.paylink.wallet.infrastructure;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paylink.provisioning")
public record LocalProvisioningProperties(boolean enabled, List<ConfiguredAccount> accounts) {

  public LocalProvisioningProperties {
    accounts = accounts == null ? List.of() : List.copyOf(accounts);
  }

  public record ConfiguredAccount(
      String role, String displayName, String email, String phone, String password) {

    @Override
    public String toString() {
      return "ConfiguredAccount[role="
          + role
          + ", displayName="
          + displayName
          + ", email="
          + email
          + ", phone="
          + phone
          + ", password=REDACTED]";
    }
  }
}
