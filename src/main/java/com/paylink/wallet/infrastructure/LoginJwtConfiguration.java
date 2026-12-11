package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.LoginTokenIssuer;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class LoginJwtConfiguration {

  private static final int MIN_KEY_BYTES = 32;

  private final SecretKey signingKey;

  LoginJwtConfiguration(@Value("${paylink.login.jwt.signing-key}") String encodedKey) {
    signingKey = decodeKey(encodedKey);
  }

  @Bean
  LoginTokenIssuer loginTokenIssuer(
      ObjectMapper json, @Value("${paylink.login.jwt.ttl}") Duration ttl) {
    return new JwtLoginTokenIssuer(json, ttl, signingKey);
  }

  @Bean
  JwtDecoder loginJwtDecoder() {
    if (signingKey == null) {
      return token -> {
        throw new BadJwtException("Login token signing key is not configured");
      };
    }

    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withSecretKey(signingKey).macAlgorithm(MacAlgorithm.HS256).build();
    JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
    timestamps.setAllowEmptyExpiryClaim(false);
    decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(List.of(timestamps)));
    return decoder;
  }

  private static SecretKey decodeKey(String encodedKey) {
    if (encodedKey.isBlank()) {
      return null;
    }
    byte[] decodedKey;
    try {
      decodedKey = Base64.getDecoder().decode(encodedKey);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("paylink.login.jwt.signing-key must be Base64-encoded");
    }
    if (decodedKey.length < MIN_KEY_BYTES) {
      throw new IllegalArgumentException(
          "paylink.login.jwt.signing-key must decode to at least 32 bytes");
    }
    return new SecretKeySpec(decodedKey, "HmacSHA256");
  }
}
