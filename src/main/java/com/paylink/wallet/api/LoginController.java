package com.paylink.wallet.api;

import com.paylink.wallet.domain.LoginService;
import com.paylink.wallet.domain.LoginService.LoginRejectedException;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LoginController {

  private final LoginService login;

  LoginController(LoginService login) {
    this.login = login;
  }

  @PostMapping("/api/v1/auth/login")
  ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(login.login(request));
  }

  @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  LoginError invalidRequest() {
    return new LoginError(
        "VALIDATION_ERROR", "Expected email and password in a JSON login request");
  }

  @ExceptionHandler
  ResponseEntity<LoginError> rejected(LoginRejectedException exception) {
    return switch (exception.reason()) {
      case INVALID_CREDENTIALS ->
          error(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid credentials");
      case BLOCKED ->
          error(HttpStatus.FORBIDDEN, "ACCOUNT_BLOCKED", "Account is temporarily blocked");
      case DISABLED -> error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Account is disabled");
      case SIGNING_UNAVAILABLE ->
          error(HttpStatus.SERVICE_UNAVAILABLE, "LOGIN_UNAVAILABLE", "Login is unavailable");
    };
  }

  private static ResponseEntity<LoginError> error(HttpStatus status, String code, String message) {
    return ResponseEntity.status(status).body(new LoginError(code, message));
  }

  private record LoginError(String code, String message) {}
}
