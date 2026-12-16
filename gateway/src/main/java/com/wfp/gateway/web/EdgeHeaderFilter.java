package com.wfp.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before everything else (also before tracing). The gateway starts the trace and the services take the caller's
 * identity only from the token (api-conventions section 10), so client-supplied trace headers, correlation ID and
 * identity headers are dropped here: a client can neither force sampling nor forge identity context.
 */
public class EdgeHeaderFilter extends OncePerRequestFilter {

    private static final Set<String> DROPPED = Set.of("traceparent", "tracestate", "baggage", "b3",
            "x-b3-traceid", "x-b3-spanid", "x-b3-sampled", "x-correlation-id", "x-user-id", "x-seller-id",
            "x-warehouse-id");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        chain.doFilter(new HeaderRequest(request, DROPPED, Map.of()), response);
    }
}
