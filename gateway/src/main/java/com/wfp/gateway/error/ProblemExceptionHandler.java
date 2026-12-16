package com.wfp.gateway.error;

import com.wfp.gateway.web.BodyTooLargeException;
import com.wfp.gateway.web.CorrelationContext;
import jakarta.servlet.http.HttpServletRequest;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error the gateway produces itself as RFC 9457 problem details with the same members as the
 * services ({@code type}, {@code code}, {@code correlationId}; api-conventions section 5). Responses of the backend
 * services are passed through untouched; only failures to reach a service become {@code 503 SERVICE_UNAVAILABLE}.
 */
@RestControllerAdvice
public class ProblemExceptionHandler extends ResponseEntityExceptionHandler {

    private final CorrelationContext correlation;

    public ProblemExceptionHandler(CorrelationContext correlation) {
        this.correlation = correlation;
    }

    private static final Logger log = LoggerFactory.getLogger(ProblemExceptionHandler.class);

    @ExceptionHandler(EdgeException.class)
    ResponseEntity<Object> handleEdge(EdgeException ex, WebRequest request) {
        return respond(ex.status(), ex.code(), ex.getMessage(), ex.headers(), request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthentication(AuthenticationException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return respond(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Authentication is required to access this resource.", headers, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        return respond(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                "You are not allowed to perform this operation.", HttpHeaders.EMPTY, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        if (hasCause(ex, BodyTooLargeException.class)) {
            return respond(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE",
                    "The request body exceeds the maximum size.", HttpHeaders.EMPTY, request);
        }
        if (isClientAbort(ex)) {
            // the caller went away: there is nobody to answer
            log.debug("Client closed the connection: {}", ex.toString());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        if (isUpstreamFailure(ex)) {
            log.warn("Backend service not reachable: {}", ex.toString());
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, "5");
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "The service is temporarily unavailable. Try again later.", headers, request);
        }
        log.error("Unhandled exception", ex);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred.", HttpHeaders.EMPTY, request);
    }

    /** Spring MVC's standard exceptions (404 for unrouted paths, 405, malformed requests) get the common shape. */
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

    private static boolean isUpstreamFailure(Throwable ex) {
        return ex instanceof ResourceAccessException || hasCause(ex, ConnectException.class)
                || hasCause(ex, SocketTimeoutException.class) || hasCause(ex, HttpTimeoutException.class)
                || hasCause(ex, UnknownHostException.class);
    }

    private static boolean isClientAbort(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getClass().getSimpleName().equals("ClientAbortException")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    private ResponseEntity<Object> respond(HttpStatus status, String code, String detail, HttpHeaders headers,
                                           WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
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
}
