package com.paylink.wallet.api;

import com.paylink.wallet.domain.CustomerRegistrationStore.DuplicateAccountException;
import com.paylink.wallet.domain.RegistrationService;
import com.paylink.wallet.domain.RegistrationService.InvalidPasswordException;
import jakarta.validation.Valid;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RegistrationController {

  private final RegistrationService registration;

  RegistrationController(RegistrationService registration) {
    this.registration = registration;
  }

  @PostMapping("/api/v1/auth/register")
  @ResponseStatus(HttpStatus.CREATED)
  RegistrationResponse register(@Valid @RequestBody RegistrationRequest request) {
    return registration.register(request);
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  RegistrationError invalidFields(MethodArgumentNotValidException exception) {
    String fields =
        exception.getBindingResult().getFieldErrors().stream()
            .map(FieldError::getField)
            .distinct()
            .sorted()
            .collect(Collectors.joining(", "));
    return new RegistrationError("VALIDATION_ERROR", "Invalid registration fields: " + fields);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  RegistrationError invalidBody() {
    return new RegistrationError("VALIDATION_ERROR", "Expected a JSON registration request.");
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  RegistrationError invalidPassword(InvalidPasswordException exception) {
    return new RegistrationError("VALIDATION_ERROR", exception.getMessage());
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.CONFLICT)
  RegistrationError duplicateAccount(DuplicateAccountException exception) {
    return new RegistrationError("ACCOUNT_ALREADY_EXISTS", exception.getMessage());
  }

  private record RegistrationError(String code, String message) {}
}
