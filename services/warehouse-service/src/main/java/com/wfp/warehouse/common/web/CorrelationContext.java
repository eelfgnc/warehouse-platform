package com.wfp.warehouse.common.web;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Access to the current trace (ADR-0012). The trace ID is the correlation ID returned as
 * {@code X-Correlation-Id}, put in every error body and log line, audit event and outbox envelope.
 * Outside an HTTP request (for example in a Kafka consumer) the trace of the consumed event is kept in the
 * logging context ({@link #MDC_TRACE_ID}, {@link #MDC_SPAN_ID}, {@link #MDC_TRACEPARENT}), so events written by the
 * handler continue it.
 */
@Component
public class CorrelationContext {

    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_SPAN_ID = "spanId";
    public static final String MDC_TRACEPARENT = "traceparent";

    private final ObjectProvider<Tracer> tracer;

    public CorrelationContext(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    /** Trace ID of the current span, or the one the correlation filter / consumer put in the logging context. */
    public Optional<String> traceId() {
        return currentSpan().map(span -> span.context().traceId())
                .or(() -> Optional.ofNullable(MDC.get(MDC_TRACE_ID)));
    }

    /** W3C {@code traceparent} value of the current span or of the consumed event, if there is one. */
    public Optional<String> traceparent() {
        return currentSpan().map(span -> "00-" + span.context().traceId() + "-" + span.context().spanId()
                + (Boolean.TRUE.equals(span.context().sampled()) ? "-01" : "-00"))
                .or(() -> Optional.ofNullable(MDC.get(MDC_TRACEPARENT)));
    }

    private Optional<Span> currentSpan() {
        Tracer t = tracer.getIfAvailable();
        return t == null ? Optional.empty() : Optional.ofNullable(t.currentSpan());
    }
}
