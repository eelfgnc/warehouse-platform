package com.wfp.catalog.common.error;

import com.wfp.catalog.common.web.CorrelationContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error as RFC 9457 problem details (api-conventions section 5). Spring MVC's own
 * exceptions go through {@link #handleExceptionInternal}, so they get the same extra members
 * ({@code type}, {@code code}, {@code correlationId}) as our own errors. Also used for 401/403
 * raised in the security filter chain.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final CorrelationContext correlation;

    public GlobalExceptionHandler(CorrelationContext correlation) {
        this.correlation = correlation;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApiException(ApiException ex, WebRequest request) {
        return respond(ex.status(), ex.code(), ex.getMessage(), HttpHeaders.EMPTY, null, request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthentication(AuthenticationException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return respond(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Authentication is required to access this resource.", headers, null, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        return respond(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                "You are not allowed to perform this operation.", HttpHeaders.EMPTY, null, request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleOptimisticLock(OptimisticLockingFailureException ex, WebRequest request) {
        return respond(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
                "The resource was modified by someone else. Reload it and try again.",
                HttpHeaders.EMPTY, null, request);
    }

    /** Last resort: log the details, tell the client nothing about them. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unhandled exception", ex);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred.", HttpHeaders.EMPTY, null, request);
    }

    /** Invalid request body: syntactically fine but violates a rule, so 422 with one entry per field. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> Map.of("field", e.getField(), "code", upperSnake(e.getCode()),
                        "message", String.valueOf(e.getDefaultMessage())))
                .toList();
        return respond(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED",
                "The request is invalid.", headers, errors, request);
    }

    /** Invalid query, path or header parameter: 400. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(e -> Map.of("field", r.getMethodParameter().getParameterName() == null
                                        ? "parameter" : r.getMethodParameter().getParameterName(),
                                "code", upperSnake(e.getCodes() == null ? null : lastSegment(e.getCodes()[0])),
                                "message", String.valueOf(e.getDefaultMessage()))))
                .toList();
        return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is invalid.", headers, errors, request);
    }

    /** Spring MVC's standard exceptions (malformed JSON, 404, 405...) get the common problem shape here. */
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

    private ResponseEntity<Object> respond(HttpStatus status, String code, String detail, HttpHeaders headers,
            List<Map<String, String>> errors, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title(code));
        if (errors != null) {
            problem.setProperty("errors", errors);
        }
        enrich(problem, code, request);
        return ResponseEntity.status(status).headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    private void enrich(ProblemDetail problem, String code, WebRequest request) {
        if (problem.getProperties() == null || !problem.getProperties().containsKey("code")) {
            problem.setType(java.net.URI.create("urn:wfp:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
            problem.setTitle(title(code));
            problem.setProperty("code", code);
        }
        if (request instanceof ServletWebRequest servlet) {
            HttpServletRequest http = servlet.getRequest();
            problem.setInstance(java.net.URI.create(http.getRequestURI()));
        }
        problem.setProperty("correlationId", correlation.traceId().orElse("unknown"));
    }

    private static String defaultCode(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "MALFORMED_REQUEST";
            case 401 -> "UNAUTHENTICATED";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "RESOURCE_NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 406 -> "NOT_ACCEPTABLE";
            case 415 -> "UNSUPPORTED_MEDIA_TYPE";
            case 503 -> "SERVICE_UNAVAILABLE";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "MALFORMED_REQUEST";
        };
    }

    private static String title(String code) {
        String words = code.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String lastSegment(String code) {
        return code.substring(code.lastIndexOf('.') + 1);
    }

    /** {@code NotBlank} becomes {@code NOT_BLANK}. */
    private static String upperSnake(String code) {
        if (code == null) {
            return "INVALID";
        }
        return code.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
    }
}
