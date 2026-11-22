package com.paylink;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;

class SmokeTest {

  @Test
  void applicationHasSpringBootAnnotation() {
    SpringBootApplication annotation =
        PaylinkApplication.class.getAnnotation(SpringBootApplication.class);
    assertNotNull(annotation, "PaylinkApplication must be annotated with @SpringBootApplication");
  }
}
