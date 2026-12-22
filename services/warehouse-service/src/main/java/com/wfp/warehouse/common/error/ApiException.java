package com.wfp.warehouse.common.error;

import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * A business or contract error that becomes a problem-details response (api-conventions section 5).
 * {@code code} is stable and in UPPER_SNAKE_CASE (for example {@code DUPLICATE_WAREHOUSE_CODE}); clients switch on it.
 * Validation errors carry {@code errors[]}.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<FieldViolation> errors;

    public ApiException(HttpStatus status, String code, String detail) {
        this(status, code, detail, List.of());
    }

    public ApiException(HttpStatus status, String code, String detail, List<FieldViolation> errors) {
        super(detail);
        this.status = status;
        this.code = code;
        this.errors = List.copyOf(errors);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldViolation> errors() {
        return errors;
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

    /** Invalid header, query or path parameter: {@code 400 VALIDATION_FAILED} (TL-1). */
    public static ApiException invalidParameter(String name, String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is invalid.",
                List.of(new FieldViolation(name, code, message)));
    }
}
