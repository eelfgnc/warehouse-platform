package com.wfp.gateway.error;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** An error raised by the gateway itself (not by a backend service); rendered as problem details. */
public class EdgeException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final HttpHeaders headers;

    public EdgeException(HttpStatus status, String code, String message) {
        this(status, code, message, HttpHeaders.EMPTY);
    }

    public EdgeException(HttpStatus status, String code, String message, HttpHeaders headers) {
        super(message);
        this.status = status;
        this.code = code;
        this.headers = headers;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public HttpHeaders headers() {
        return headers;
    }
}
