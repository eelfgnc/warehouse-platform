package com.wfp.catalog.common.error;

/**
 * One entry of {@code errors[]} in a validation problem (api-conventions section 5).
 *
 * @param field   JSON path of a body field ({@code lines[0].quantity}), or the name of the header / query / path parameter
 * @param code    stable UPPER_SNAKE code ({@code REQUIRED}, {@code SIZE}, {@code INVALID_FORMAT}...)
 * @param message human-readable English
 */
public record FieldViolation(String field, String code, String message) {
}
