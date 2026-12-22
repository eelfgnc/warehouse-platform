package com.wfp.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Exposes the trace ID (ADR-0012) as {@code X-Correlation-Id} on every response and forwards the gateway's span to the
 * service as {@code traceparent} plus {@code X-Correlation-Id}. The span itself is created by Micrometer Tracing
 * (the incoming trace headers were dropped by {@link EdgeHeaderFilter}). The services also set the header on their
 * responses; that copy is ignored so the client sees exactly one. Runs first in the security filter chain, so
 * 401/403/429 responses carry the header as well.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String TRACEPARENT = "traceparent";

    private final CorrelationContext correlation;

    public CorrelationIdFilter(CorrelationContext correlation) {
        this.correlation = correlation;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        boolean generated = false;
        String traceId = correlation.traceId().orElse(null);
        if (traceId == null) {
            // Tracing is not available (should not happen): still correlate logs and errors.
            traceId = UUID.randomUUID().toString().replace("-", "");
            MDC.put(CorrelationContext.MDC_TRACE_ID, traceId);
            MDC.put(CorrelationContext.MDC_SPAN_ID, newSpanId());
            generated = true;
        }
        String traceparent = correlation.traceparent().orElseGet(() -> "00-" + correlation.traceId().orElseThrow()
                + "-" + Optional.ofNullable(MDC.get(CorrelationContext.MDC_SPAN_ID))
                        .orElseGet(CorrelationIdFilter::newSpanId) + "-00");
        response.setHeader(HEADER, traceId);
        try {
            chain.doFilter(
                    new HeaderRequest(request, Set.of(), Map.of(TRACEPARENT, traceparent, "x-correlation-id", traceId)),
                    new SingleCorrelationHeader(response));
        } finally {
            if (generated) {
                MDC.remove(CorrelationContext.MDC_TRACE_ID);
                MDC.remove(CorrelationContext.MDC_SPAN_ID);
            }
        }
    }

    private static String newSpanId() {
        return String.format("%016x", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
    }

    /** Ignores attempts (by the proxied service's response) to set the correlation header again. */
    private static final class SingleCorrelationHeader extends HttpServletResponseWrapper {

        SingleCorrelationHeader(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setHeader(String name, String value) {
            if (!HEADER.equalsIgnoreCase(name)) {
                super.setHeader(name, value);
            }
        }

        @Override
        public void addHeader(String name, String value) {
            if (!HEADER.equalsIgnoreCase(name)) {
                super.addHeader(name, value);
            }
        }
    }
}
