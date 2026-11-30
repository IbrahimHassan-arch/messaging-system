package com.example.common;

import org.springframework.http.HttpStatus;

/** A business error that maps directly to an HTTP status (see GlobalExceptionHandler). */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
