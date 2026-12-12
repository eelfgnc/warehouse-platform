package com.wfp.catalog.common.web;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Access to the current trace (ADR-0012). The trace ID is the correlation ID returned as
 * {@code X-Correlation-Id}, put in every error body and log line, audit event and outbox envelope.
 */
@Component
public class CorrelationContext {

    static final String MDC_TRACE_ID = "traceId";

    private final ObjectProvider<Tracer> tracer;

    public CorrelationContext(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    /** Trace ID of the current span, or the one the correlation filter put in the logging context. */
    public Optional<String> traceId() {
        return currentSpan().map(span -> span.context().traceId())
                .or(() -> Optional.ofNullable(MDC.get(MDC_TRACE_ID)));
    }

    /** W3C {@code traceparent} value of the current span, if there is one. */
    public Optional<String> traceparent() {
        return currentSpan().map(span -> "00-" + span.context().traceId() + "-" + span.context().spanId()
                + (Boolean.TRUE.equals(span.context().sampled()) ? "-01" : "-00"));
    }

    private Optional<Span> currentSpan() {
        Tracer t = tracer.getIfAvailable();
        return t == null ? Optional.empty() : Optional.ofNullable(t.currentSpan());
    }
}
