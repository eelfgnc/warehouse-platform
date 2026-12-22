package com.wfp.warehouse.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Adds {@code X-Correlation-Id} (the trace ID) to every response. The tracing infrastructure
 * normally provides the trace (started by the gateway, propagated via {@code traceparent});
 * if there is none, a new ID is generated so errors and logs can still be correlated.
 * Runs first in the security filter chain, so 401/403 responses carry the header as well.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";

    private final CorrelationContext correlation;

    public CorrelationIdFilter(CorrelationContext correlation) {
        this.correlation = correlation;
    }

    private static final Pattern TRACEPARENT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");

    private static String fromTraceparent(String header) {
        if (header != null) {
            Matcher m = TRACEPARENT.matcher(header);
            if (m.matches()) {
                return m.group(1);
            }
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String newSpanId() {
        return String.format("%016x", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        boolean generated = false;
        String traceId = correlation.traceId().orElse(null);
        if (traceId == null) {
            traceId = fromTraceparent(request.getHeader("traceparent"));
            MDC.put(CorrelationContext.MDC_TRACE_ID, traceId);
            MDC.put(CorrelationContext.MDC_SPAN_ID, newSpanId());
            generated = true;
        }
        response.setHeader(HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (generated) {
                MDC.remove(CorrelationContext.MDC_TRACE_ID);
                MDC.remove(CorrelationContext.MDC_SPAN_ID);
            }
        }
    }
}
