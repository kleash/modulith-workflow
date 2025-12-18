package com.modulith.workflow.platform.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import javax.validation.Validation;
import javax.validation.Validator;
import javax.validation.constraints.NotBlank;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void handleOpsExceptionIncludesTraceId() {
        MDC.put("traceId", "trace-1");
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        OpsException ex = new OpsException("OPS_ERROR", HttpStatus.CONFLICT, "boom", List.of("detail"));
        ResponseEntity<?> response = handler.handleOpsException(ex);
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(body).isNotNull();
        assertThat(body).extracting("traceId").isEqualTo("trace-1");
        assertThat(body).extracting("errorCode").isEqualTo("OPS_ERROR");
    }

    @Test
    void handleValidationReturnsFieldErrors() throws Exception {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        Method method = DummyHandler.class.getDeclaredMethod("handle", DummyRequest.class);
        MethodParameter parameter = new MethodParameter(method, 0);
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new DummyRequest(""), "dummy");
        bindingResult.addError(new FieldError("dummy", "name", "must not be blank"));
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(parameter, bindingResult);

        ResponseEntity<?> response = handler.handleValidation(ex);
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(body).isNotNull();
        assertThat(body).extracting("errorCode").isEqualTo("VALIDATION_ERROR");
        assertThat(body).extracting("details").asList().contains("name: must not be blank");
    }

    @Test
    void handleConstraintViolationReturnsDetails() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        Set<ConstraintViolation<DummyRequest>> violations = validator.validate(new DummyRequest(""));
        ConstraintViolationException ex = new ConstraintViolationException(violations);

        ResponseEntity<?> response = handler.handleConstraintViolation(ex);
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(body).isNotNull();
        assertThat(body).extracting("details").asList().isNotEmpty();
    }

    @Test
    void handleIllegalArgumentUsesBadRequest() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<?> response = handler.handleIllegalArgument(new IllegalArgumentException("bad"));
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(body).isNotNull();
        assertThat(body).extracting("errorCode").isEqualTo("INVALID_REQUEST");
    }

    @Test
    void handleAccessDeniedUsesForbidden() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<?> response = handler.handleAccessDenied(new AccessDeniedException("denied"));
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(body).isNotNull();
        assertThat(body).extracting("errorCode").isEqualTo("FORBIDDEN");
    }

    @Test
    void handleGenericUsesInternalServerError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<?> response = handler.handleGeneric(new RuntimeException("boom"));
        Object body = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(body).isNotNull();
        assertThat(body).extracting("errorCode").isEqualTo("UNEXPECTED_ERROR");
    }

    static class DummyHandler {
        public void handle(DummyRequest request) {
        }
    }

    static class DummyRequest {
        @NotBlank
        private final String name;

        DummyRequest(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }
}
