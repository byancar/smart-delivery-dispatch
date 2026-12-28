package com.smartdelivery.dispatch.local.model;

/** The geographic index could not answer; this must not be treated as an empty area. */
public class LocationIndexUnavailableException extends RuntimeException {
    public LocationIndexUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
