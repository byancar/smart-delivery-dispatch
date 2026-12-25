package com.smartdelivery.dispatch.local;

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
        var response = ResponseEntity.status(error.status);
        if (error.status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(body(error.code, error.getMessage()));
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
