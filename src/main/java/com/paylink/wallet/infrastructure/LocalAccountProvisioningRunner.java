package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.AccountCredentialRules;
import jakarta.persistence.EntityManager;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("local")
class LocalAccountProvisioningRunner implements ApplicationRunner {

  private final EntityManager entities;
  private final LocalProvisioningProperties properties;
  private final PasswordEncoder passwordEncoder;
  private final int minimumPasswordLength;

  LocalAccountProvisioningRunner(
      EntityManager entities,
      LocalProvisioningProperties properties,
      PasswordEncoder passwordEncoder,
      @Value("${paylink.registration.minimum-password-length}") int minimumPasswordLength) {
    this.entities = entities;
    this.properties = properties;
    this.passwordEncoder = passwordEncoder;
    this.minimumPasswordLength = minimumPasswordLength;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments arguments) {
    if (!properties.enabled() || properties.accounts().isEmpty()) {
      return;
    }

    Set<String> configuredEmails = new HashSet<>();
    for (LocalProvisioningProperties.ConfiguredAccount configured : properties.accounts()) {
      if (isUnconfigured(configured)) {
        continue;
      }
      ProvisionedAccount account = validate(configured);
      if (!configuredEmails.add(account.email())) {
        throw new IllegalStateException("Local account configuration contains a duplicate email");
      }
      provision(account);
    }
    entities.flush();
  }

  private boolean isUnconfigured(LocalProvisioningProperties.ConfiguredAccount account) {
    return (account.role() == null || account.role().isBlank())
        && (account.displayName() == null || account.displayName().isBlank())
        && (account.email() == null || account.email().isBlank())
        && (account.phone() == null || account.phone().isBlank())
        && (account.password() == null || account.password().isBlank());
  }

  private ProvisionedAccount validate(LocalProvisioningProperties.ConfiguredAccount configured) {
    String role = required(configured.role(), "role").toUpperCase(Locale.ROOT);
    if (!Set.of("AGENT", "SUPPORT", "ADMIN").contains(role)) {
      throw new IllegalStateException("Local account configuration contains an unsupported role");
    }

    String displayName = required(configured.displayName(), "display name");
    if (displayName.length() > 120) {
      throw new IllegalStateException("Local account display name is too long");
    }

    String email = AccountCredentialRules.normalizeEmail(required(configured.email(), "email"));
    if (email.length() > 254 || email.chars().anyMatch(Character::isWhitespace)) {
      throw new IllegalStateException("Local account email is invalid");
    }

    String password = configured.password();
    if (password == null
        || password.isBlank()
        || password.codePointCount(0, password.length()) < minimumPasswordLength
        || AccountCredentialRules.exceedsBcryptLimit(password)) {
      throw new IllegalStateException("Local account password does not meet the password rules");
    }

    String phone = configured.phone();
    if (phone != null && phone.isBlank()) {
      phone = null;
    } else if (phone != null) {
      phone = phone.strip();
      if (phone.length() > 20) {
        throw new IllegalStateException("Local account phone number is too long");
      }
    }
    return new ProvisionedAccount(role, displayName, email, phone, password);
  }

  private void provision(ProvisionedAccount configured) {
    AccountEntity existing = findByEmail(configured.email());
    if (existing != null) {
      if (!configured.role().equals(existing.accountType())) {
        throw new IllegalStateException(
            "Configured local account email belongs to an account with a different role");
      }
      if ("AGENT".equals(configured.role()) && existing.walletId().isEmpty()) {
        createAgentWallet(existing);
      }
      return;
    }

    AccountEntity account =
        AccountEntity.provisioned(
            configured.role(),
            configured.displayName(),
            configured.email(),
            configured.phone(),
            passwordEncoder.encode(configured.password()));
    entities.persist(account);
    if ("AGENT".equals(configured.role())) {
      createAgentWallet(account);
    }
  }

  private AccountEntity findByEmail(String email) {
    List<AccountEntity> matches =
        entities
            .createQuery(
                "select account from AccountEntity account where account.email = :email",
                AccountEntity.class)
            .setParameter("email", email)
            .setMaxResults(1)
            .getResultList();
    return matches.isEmpty() ? null : matches.getFirst();
  }

  private void createAgentWallet(AccountEntity account) {
    WalletEntity wallet = new WalletEntity(account);
    entities.persist(wallet);
    entities.persist(new LedgerAccountEntity(wallet, "WALLET_AVAILABLE"));
    entities.persist(new LedgerAccountEntity(wallet, "WALLET_HELD"));
  }

  private String required(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("Local account configuration requires a " + field);
    }
    return value.strip();
  }

  private record ProvisionedAccount(
      String role, String displayName, String email, String phone, String password) {}
}
