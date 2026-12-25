package com.smartdelivery.dispatch.local.controller;

import com.smartdelivery.dispatch.local.model.DispatchFailure;

import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = LocalDispatchController.class)
class LocalDispatchErrors {
    record ErrorBody(String code, String description, String traceId) {}

    @ExceptionHandler(DispatchFailure.class)
    ResponseEntity<ErrorBody> domain(DispatchFailure error) {
        HttpStatus status = switch (error.kind()) {
            case INVALID -> HttpStatus.BAD_REQUEST;
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case EXPIRED -> HttpStatus.GONE;
        };
        var response = ResponseEntity.status(status);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(body(error.code(), error.getMessage()));
    }

    @ExceptionHandler({ServletRequestBindingException.class, MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalid(Exception error) {
        String description = "Check the required headers, path parameters and request body";
        if (error instanceof MethodArgumentNotValidException validation
                && validation.getBindingResult().getFieldError() != null) {
            description = "Invalid field: " + validation.getBindingResult().getFieldError().getField();
        }
        return ResponseEntity.badRequest().body(body("INVALID_REQUEST", description));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<ErrorBody> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(body("CONSTRAINT_CONFLICT", "Operation conflicts with persisted state"));
    }

    private ErrorBody body(String code, String description) {
        return new ErrorBody(code, description, UUID.randomUUID().toString());
    }
}
