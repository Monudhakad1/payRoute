package com.payroute.api;

import com.payroute.payment.IdempotencyConflictException;
import com.payroute.payment.IdempotencyInProgressException;
import com.payroute.payment.IllegalTransitionException;
import com.payroute.payment.PaymentNotFoundException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.List;

/**
 * 400 for a malformed or invalid request; 409 for a request that is valid but conflicts with
 * the state of the system.
 */
@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> invalidBody(MethodArgumentNotValidException e) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(f -> snake(f.getField()) + ": " + f.getDefaultMessage()).sorted().toList();
        return ResponseEntity.badRequest()
                .body(new ErrorResponse("validation_failed", "request is invalid", details));
    }

    /** Raised when a header constraint is present: Spring then validates every parameter together. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ErrorResponse> invalidMethod(HandlerMethodValidationException e) {
        var details = new java.util.ArrayList<String>();
        for (var result : e.getAllValidationResults()) {
            if (result instanceof org.springframework.validation.method.ParameterErrors errors) {
                errors.getFieldErrors().forEach(f -> details.add(snake(f.getField()) + ": " + f.getDefaultMessage()));
            } else {
                String name = result.getMethodParameter().hasParameterAnnotation(
                        org.springframework.web.bind.annotation.RequestHeader.class)
                        ? "Idempotency-Key" : String.valueOf(result.getMethodParameter().getParameterName());
                result.getResolvableErrors().forEach(r -> details.add(name + ": " + r.getDefaultMessage()));
            }
        }
        details.sort(null);
        return ResponseEntity.badRequest()
                .body(new ErrorResponse("validation_failed", "request is invalid", details));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ErrorResponse> invalidParameter(ConstraintViolationException e) {
        return ResponseEntity.badRequest().body(ErrorResponse.of("validation_failed", e.getMessage()));
    }

    private static String snake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ErrorResponse> missingHeader(MissingRequestHeaderException e) {
        return ResponseEntity.badRequest()
                .body(ErrorResponse.of("missing_header", e.getHeaderName() + " header is required"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest()
                .body(ErrorResponse.of("malformed_body", "body is not valid JSON for this endpoint"));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ResponseEntity<ErrorResponse> conflict(IdempotencyConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of("idempotency_key_reused", e.getMessage()));
    }

    @ExceptionHandler(IdempotencyInProgressException.class)
    ResponseEntity<ErrorResponse> inProgress(IdempotencyInProgressException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).header("Retry-After", "1")
                .body(ErrorResponse.of("idempotency_key_in_progress", e.getMessage()));
    }

    @ExceptionHandler(IllegalTransitionException.class)
    ResponseEntity<ErrorResponse> illegalTransition(IllegalTransitionException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of("illegal_transition", e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ErrorResponse> badArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(ErrorResponse.of("bad_request", e.getMessage()));
    }

    @ExceptionHandler(PaymentNotFoundException.class)
    ResponseEntity<ErrorResponse> notFound(PaymentNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ErrorResponse.of("not_found", e.getMessage()));
    }
}
