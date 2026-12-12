package com.wfp.catalog.common.error;

import org.springframework.http.HttpStatus;

/**
 * A business or contract error that becomes a problem-details response (api-conventions section 5).
 * {@code code} is stable and in UPPER_SNAKE_CASE (for example {@code DUPLICATE_SKU}); clients switch on it.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static ApiException notFound(String detail) {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", detail);
    }

    public static ApiException conflict(String code, String detail) {
        return new ApiException(HttpStatus.CONFLICT, code, detail);
    }

    public static ApiException unprocessable(String code, String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail);
    }
}
