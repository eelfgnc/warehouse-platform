package com.wfp.attachment.common.error;

import com.wfp.attachment.common.web.CorrelationContext;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.InvalidFormatException;

/**
 * Renders every error as RFC 9457 problem details (api-conventions section 5, TL-1):
 * <ul>
 *   <li>request body rule violations: {@code 422 VALIDATION_FAILED}, {@code errors[].field} is the JSON path;</li>
 *   <li>malformed JSON / wrong body types: {@code 400 MALFORMED_REQUEST}; an unknown enum string is {@code 422 VALIDATION_FAILED};</li>
 *   <li>invalid or missing path/query parameters and headers: {@code 400 VALIDATION_FAILED}, {@code errors[].field} is the name.</li>
 * </ul>
 * Spring MVC's own exceptions go through {@link #handleExceptionInternal}, so they get the same extra members
 * ({@code type}, {@code code}, {@code correlationId}) as our own errors. Also used for 401/403 raised in the
 * security filter chain.
 */
@RestControllerAdvice
@Slf4j
@RequiredArgsConstructor
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private final CorrelationContext correlation;

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApiException(ApiException ex, WebRequest request) {
        return respond(ex.status(), ex.code(), ex.getMessage(), HttpHeaders.EMPTY, ex.errors(), request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthentication(AuthenticationException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return respond(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Authentication is required to access this resource.", headers, List.of(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        return respond(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                "You are not allowed to perform this operation.", HttpHeaders.EMPTY, List.of(), request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleOptimisticLock(OptimisticLockingFailureException ex, WebRequest request) {
        return respond(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
                "The resource was modified by someone else. Reload it and try again.",
                HttpHeaders.EMPTY, List.of(), request);
    }

    /** A multipart body that cannot be read (truncated or malformed). Too large uploads are 413, handled by the base class. */
    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Object> handleMultipart(MultipartException ex, WebRequest request) {
        return respond(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "The multipart request could not be read.",
                HttpHeaders.EMPTY, List.of(), request);
    }

    /** Last resort: log the details, tell the client nothing about them. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unhandled exception", ex);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred.", HttpHeaders.EMPTY, List.of(), request);
    }

    /** Request body rule violation: 422, one entry per field with its JSON path. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(e -> errors.add(
                new FieldViolation(e.getField(), upperSnake(e.getCode()), String.valueOf(e.getDefaultMessage()))));
        ex.getBindingResult().getGlobalErrors().forEach(e -> errors.add(
                new FieldViolation("", upperSnake(e.getCode()), String.valueOf(e.getDefaultMessage()))));
        return respond(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.", headers, errors, request);
    }

    /**
     * Raised instead of {@link MethodArgumentNotValidException} as soon as any parameter of the handler carries a
     * constraint (for example {@code @RequestHeader @Size}). Body errors stay 422 with JSON paths; errors of
     * headers, query and path parameters make it a 400.
     */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> bodyErrors = new ArrayList<>();
        List<FieldViolation> parameterErrors = new ArrayList<>();
        ex.visitResults(new HandlerMethodValidationException.Visitor() {
            @Override
            public void cookieValue(org.springframework.web.bind.annotation.CookieValue annotation, ParameterValidationResult result) {
                parameterErrors(result, annotation.name().isEmpty() ? annotation.value() : annotation.name());
            }

            @Override
            public void matrixVariable(org.springframework.web.bind.annotation.MatrixVariable annotation, ParameterValidationResult result) {
                parameterErrors(result, annotation.name().isEmpty() ? annotation.value() : annotation.name());
            }

            @Override
            public void modelAttribute(org.springframework.web.bind.annotation.ModelAttribute annotation, ParameterErrors errors) {
                bodyErrors(errors);
            }

            @Override
            public void pathVariable(org.springframework.web.bind.annotation.PathVariable annotation, ParameterValidationResult result) {
                parameterErrors(result, annotation.name().isEmpty() ? annotation.value() : annotation.name());
            }

            @Override
            public void requestBody(org.springframework.web.bind.annotation.RequestBody annotation, ParameterErrors errors) {
                bodyErrors(errors);
            }

            @Override
            public void requestHeader(RequestHeader annotation, ParameterValidationResult result) {
                parameterErrors(result, annotation.name().isEmpty() ? annotation.value() : annotation.name());
            }

            @Override
            public void requestParam(RequestParam annotation, ParameterValidationResult result) {
                parameterErrors(result, annotation == null || (annotation.name().isEmpty() && annotation.value().isEmpty())
                        ? null : annotation.name().isEmpty() ? annotation.value() : annotation.name());
            }

            @Override
            public void requestPart(org.springframework.web.bind.annotation.RequestPart annotation, ParameterErrors errors) {
                bodyErrors(errors);
            }

            @Override
            public void other(ParameterValidationResult result) {
                parameterErrors(result, null);
            }

            private void bodyErrors(ParameterErrors errors) {
                errors.getFieldErrors().forEach(e -> bodyErrors.add(
                        new FieldViolation(e.getField(), upperSnake(e.getCode()), String.valueOf(e.getDefaultMessage()))));
                errors.getGlobalErrors().forEach(e -> bodyErrors.add(
                        new FieldViolation("", upperSnake(e.getCode()), String.valueOf(e.getDefaultMessage()))));
            }

            private void parameterErrors(ParameterValidationResult result, String name) {
                String field = name != null ? name : result.getMethodParameter().getParameterName() != null
                        ? result.getMethodParameter().getParameterName() : "parameter";
                for (MessageSourceResolvable e : result.getResolvableErrors()) {
                    String[] codes = e.getCodes();
                    parameterErrors.add(new FieldViolation(field,
                            upperSnake(codes == null || codes.length == 0 ? null : codes[codes.length - 1]),
                            String.valueOf(e.getDefaultMessage())));
                }
            }
        });
        if (parameterErrors.isEmpty()) {
            return respond(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.", headers, bodyErrors, request);
        }
        parameterErrors.addAll(bodyErrors);
        return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is invalid.", headers, parameterErrors, request);
    }

    /**
     * Malformed JSON and wrong body types stay {@code 400 MALFORMED_REQUEST} (TL-1). The one exception is an unknown
     * <em>string</em> for an enum field (for example {@code "trackingMode": "BOX"}): that is a wrong value, a field rule
     * violation, so {@code 422 VALIDATION_FAILED} with the field path in Bean Validation format ({@code lines[1].mode}).
     * Numbers, booleans, objects and arrays for an enum are wrong types and stay 400 (ordinals are disabled in
     * {@code JacksonConfig}). Reading stops at the first bad value, so other field errors are not reported in the same response.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex.getCause() instanceof InvalidFormatException invalid && invalid.getValue() instanceof String
                && invalid.getTargetType() != null && invalid.getTargetType().isEnum()) {
            String allowed = Arrays.stream(invalid.getTargetType().getEnumConstants()).map(Object::toString)
                    .collect(Collectors.joining(", "));
            return respond(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.", headers,
                    List.of(new FieldViolation(jsonPath(invalid), "INVALID_ENUM_VALUE", "must be one of " + allowed)),
                    request);
        }
        return super.handleHttpMessageNotReadable(ex, headers, status, request);
    }

    /** Property names joined with dots, indexes as {@code [i]}: the same format as Bean Validation paths. */
    private static String jsonPath(InvalidFormatException ex) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference ref : ex.getPath()) {
            if (ref.getPropertyName() != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(ref.getPropertyName());
            } else if (ref.getIndex() >= 0) {
                path.append('[').append(ref.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    /** A required header (for example {@code Idempotency-Key}) is missing: 400 VALIDATION_FAILED. */
    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(ServletRequestBindingException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex instanceof MissingRequestHeaderException header) {
            return invalidParameter(header.getHeaderName(), "REQUIRED", "header is required", headers, request);
        }
        return super.handleServletRequestBindingException(ex, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMissingServletRequestParameter(MissingServletRequestParameterException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return invalidParameter(ex.getParameterName(), "REQUIRED", "parameter is required", headers, request);
    }

    /** A path or query parameter of the wrong type (a non-UUID id, {@code page=abc}). */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String name = ex instanceof MethodArgumentTypeMismatchException m ? m.getName() : ex.getPropertyName();
        return invalidParameter(name == null ? "parameter" : name, "INVALID_FORMAT", "has an invalid format", headers, request);
    }

    /** Spring MVC's standard exceptions (malformed JSON, 404, 405, 413...) get the common problem shape here. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            enrich(problem, defaultCode(statusCode), request);
            return ResponseEntity.status(statusCode).headers(response.getHeaders())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
        }
        return response;
    }

    private ResponseEntity<Object> invalidParameter(String name, String code, String message, HttpHeaders headers,
                                                    WebRequest request) {
        return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is invalid.", headers,
                List.of(new FieldViolation(name, code, message)), request);
    }

    private ResponseEntity<Object> respond(HttpStatus status, String code, String detail, HttpHeaders headers,
            List<FieldViolation> errors, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title(code));
        if (!errors.isEmpty()) {
            problem.setProperty("errors", errors);
        }
        enrich(problem, code, request);
        return ResponseEntity.status(status).headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    private void enrich(ProblemDetail problem, String code, WebRequest request) {
        if (problem.getProperties() == null || !problem.getProperties().containsKey("code")) {
            problem.setType(URI.create("urn:wfp:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
            problem.setTitle(title(code));
            problem.setProperty("code", code);
        }
        if (request instanceof ServletWebRequest servlet) {
            HttpServletRequest http = servlet.getRequest();
            problem.setInstance(URI.create(http.getRequestURI()));
        }
        problem.setProperty("correlationId", correlation.traceId().orElse("unknown"));
    }

    /**
     * Generic code for a status. api-conventions section 5 has no dedicated 405/406 codes, so those keep their
     * HTTP status and use the generic {@code MALFORMED_REQUEST}; 413 and 415 have codes from TL-3.
     */
    private static String defaultCode(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> "UNAUTHENTICATED";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "RESOURCE_NOT_FOUND";
            case 413 -> "FILE_TOO_LARGE";
            case 415 -> "UNSUPPORTED_MEDIA_TYPE";
            case 503 -> "SERVICE_UNAVAILABLE";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "MALFORMED_REQUEST";
        };
    }

    private static String title(String code) {
        String words = code.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** {@code NotBlank} becomes {@code NOT_BLANK}. */
    private static String upperSnake(String code) {
        if (code == null) {
            return "INVALID";
        }
        return code.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
    }
}
