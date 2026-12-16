package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.LoginTokenIssuer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import tools.jackson.databind.ObjectMapper;

class JwtLoginTokenIssuer implements LoginTokenIssuer {

  private static final String HMAC_ALGORITHM = "HmacSHA256";
  private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

  private final ObjectMapper json;
  private final String header;
  private final long expiresIn;
  private final SecretKey signingKey;

  JwtLoginTokenIssuer(ObjectMapper json, Duration ttl, SecretKey signingKey) {
    if (ttl.isZero() || ttl.isNegative() || ttl.getNano() != 0) {
      throw new IllegalArgumentException(
          "paylink.login.jwt.ttl must be a positive whole-second duration");
    }
    this.json = json;
    this.header =
        BASE64_URL.encodeToString(json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
    this.expiresIn = ttl.toSeconds();
    this.signingKey = signingKey;
  }

  @Override
  public Optional<IssuedToken> issue(UUID accountId, Instant issuedAt) {
    if (signingKey == null) {
      return Optional.empty();
    }
    var claims =
        Map.of(
            "sub", accountId.toString(),
            "iat", issuedAt.getEpochSecond(),
            "exp", issuedAt.plusSeconds(expiresIn).getEpochSecond());
    String signingInput = header + "." + BASE64_URL.encodeToString(json.writeValueAsBytes(claims));
    try {
      Mac mac = Mac.getInstance(HMAC_ALGORITHM);
      mac.init(signingKey);
      byte[] signature = mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII));
      return Optional.of(
          new IssuedToken(signingInput + "." + BASE64_URL.encodeToString(signature), expiresIn));
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Could not sign login JWT", exception);
    }
  }
}
