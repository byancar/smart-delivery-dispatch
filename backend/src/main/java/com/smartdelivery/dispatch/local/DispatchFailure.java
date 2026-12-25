package com.smartdelivery.dispatch.local;

import org.springframework.http.HttpStatus;

final class DispatchFailure extends RuntimeException {
    final HttpStatus status;
    final String code;

    DispatchFailure(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static DispatchFailure conflict(String code, String message) {
        return new DispatchFailure(HttpStatus.CONFLICT, code, message);
    }

    static DispatchFailure missing() {
        return new DispatchFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found");
    }
}
