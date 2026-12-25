package com.smartdelivery.dispatch.local.model;

public final class DispatchFailure extends RuntimeException {
    public enum Kind { INVALID, UNAUTHORIZED, FORBIDDEN, MISSING, CONFLICT, EXPIRED }

    private final Kind kind;
    private final String code;

    public DispatchFailure(Kind kind, String code, String message) {
        super(message);
        this.kind = kind;
        this.code = code;
    }

    public Kind kind() {
        return kind;
    }

    public String code() {
        return code;
    }

    public static DispatchFailure conflict(String code, String message) {
        return new DispatchFailure(Kind.CONFLICT, code, message);
    }

    public static DispatchFailure missing() {
        return new DispatchFailure(Kind.MISSING, "NOT_FOUND", "Resource not found");
    }
}
