package com.paylink.wallet.infrastructure;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;
import static org.springframework.security.web.util.matcher.RequestMatchers.allOf;
import static org.springframework.security.web.util.matcher.RequestMatchers.anyOf;
import static org.springframework.security.web.util.matcher.RequestMatchers.not;

import com.paylink.wallet.domain.AccountLoginStore;
import com.paylink.wallet.domain.AccountLoginStore.AccountSecurity;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class AccountSecurityConfiguration {

  @Bean
  SecurityFilterChain accountSecurityFilterChain(
      HttpSecurity http,
      JwtDecoder loginJwtDecoder,
      AccountLoginStore accounts,
      ObjectMapper json) {
    RequestMatcher guestRoutes =
        anyOf(
            pathPattern(HttpMethod.POST, "/api/v1/auth/register"),
            pathPattern(HttpMethod.POST, "/api/v1/auth/login"),
            pathPattern(HttpMethod.POST, "/api/v1/callbacks/topupnet"));
    AuthenticationEntryPoint entryPoint =
        (request, response, exception) -> rejectAuthentication(response, exception, json);

    return http.securityMatcher(allOf(pathPattern("/api/v1/**"), not(guestRoutes)))
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
        .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint))
        .oauth2ResourceServer(
            resource ->
                resource
                    .authenticationEntryPoint(entryPoint)
                    .jwt(
                        jwt ->
                            jwt.decoder(loginJwtDecoder)
                                .jwtAuthenticationConverter(
                                    token -> authenticate(token, accounts))))
        .build();
  }

  private static JwtAuthenticationToken authenticate(Jwt jwt, AccountLoginStore accounts) {
    UUID accountId;
    try {
      accountId = UUID.fromString(Objects.toString(jwt.getSubject(), ""));
    } catch (IllegalArgumentException exception) {
      throw new InvalidBearerTokenException("Invalid account subject", exception);
    }
    AccountSecurity account =
        accounts
            .findSecurityById(accountId)
            .orElseThrow(() -> new InvalidBearerTokenException("Account no longer exists"));
    if (account.isBlockedAt(Instant.now())) {
      throw new LockedException("Account is temporarily blocked");
    }
    if (!account.isActive()) {
      throw new DisabledException("Account is disabled");
    }
    return new JwtAuthenticationToken(
        jwt, List.of(new SimpleGrantedAuthority("ROLE_" + account.role())), accountId.toString());
  }

  private static void rejectAuthentication(
      HttpServletResponse response, AuthenticationException exception, ObjectMapper json)
      throws IOException {
    switch (exception) {
      case LockedException blocked ->
          writeError(response, json, HttpStatus.FORBIDDEN, "ACCOUNT_BLOCKED", blocked.getMessage());
      case DisabledException disabled ->
          writeError(response, json, HttpStatus.FORBIDDEN, "FORBIDDEN", disabled.getMessage());
      default -> {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeError(
            response,
            json,
            HttpStatus.UNAUTHORIZED,
            "UNAUTHENTICATED",
            "Authentication is required");
      }
    }
  }

  private static void writeError(
      HttpServletResponse response,
      ObjectMapper json,
      HttpStatus status,
      String code,
      String message)
      throws IOException {
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    json.writeValue(response.getOutputStream(), Map.of("code", code, "message", message));
  }
}
