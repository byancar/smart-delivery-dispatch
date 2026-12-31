package com.smartdelivery.dispatch.local.controller;

import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.LocationIndexUnavailableException;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice(assignableTypes = {LocalDispatchController.class,
        com.smartdelivery.dispatch.messaging.controller.NotificationController.class})
class LocalDispatchErrors extends ResponseEntityExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(LocalDispatchErrors.class);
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
        var response = ResponseEntity.status(status).contentType(org.springframework.http.MediaType.APPLICATION_JSON);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(body(error.code(), error.getMessage()));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception error, Object ignoredBody, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            return super.handleExceptionInternal(error, internalError(error), headers, status, request);
        }
        if (!(error instanceof ServletRequestBindingException || error instanceof MethodArgumentNotValidException
                || error instanceof HttpMessageNotReadableException
                || error instanceof org.springframework.beans.TypeMismatchException)) {
            return super.handleExceptionInternal(error, body("HTTP_" + status.value(), error.getMessage()),
                    headers, status, request);
        }
        String description = "Check the required headers, path parameters and request body";
        if (error instanceof MethodArgumentNotValidException validation
                && validation.getBindingResult().getFieldError() != null) {
            description = "Invalid field: " + validation.getBindingResult().getFieldError().getField();
        }
        return super.handleExceptionInternal(error, body("INVALID_REQUEST", description), headers, status, request);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<ErrorBody> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(body("CONSTRAINT_CONFLICT", "Operation conflicts with persisted state"));
    }

    @ExceptionHandler(LocationIndexUnavailableException.class)
    ResponseEntity<ErrorBody> locationIndex(LocationIndexUnavailableException error) {
        LOGGER.warn("Location index request failed", error);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(body("LOCATION_INDEX_UNAVAILABLE", "Location index is unavailable; retry shortly"));
    }

    @ExceptionHandler(com.smartdelivery.dispatch.messaging.service.BrokerUnavailable.class)
    ResponseEntity<ErrorBody> messaging() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(body("BROKER_UNAVAILABLE", "Kafka did not acknowledge the event; retry shortly"));
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<ErrorBody> responseStatus(org.springframework.web.server.ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode())
                .body(body("HTTP_" + error.getStatusCode().value(), error.getReason()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception error) {
        return ResponseEntity.internalServerError().body(internalError(error));
    }

    private ErrorBody internalError(Exception error) {
        ErrorBody response = body("INTERNAL_ERROR", "An unexpected error occurred");
        LOGGER.error("Dispatch request failed (traceId={})", response.traceId(), error);
        return response;
    }

    private ErrorBody body(String code, String description) {
        return new ErrorBody(code, description, UUID.randomUUID().toString());
    }
}
