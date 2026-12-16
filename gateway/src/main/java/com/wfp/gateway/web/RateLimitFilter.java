package com.wfp.gateway.web;

import com.wfp.gateway.error.EdgeException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * In-memory fixed-window rate limit per user (ADR-0009; generous in v1). Keyed by the token subject, or by the
 * remote address for unauthenticated requests. Exceeding it returns {@code 429 RATE_LIMITED} with {@code Retry-After}.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MILLIS = 60_000;

    private record Window(long start, int count) {
    }

    private final int limit;
    private final Clock clock;
    private final HandlerExceptionResolver resolver;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanup = new AtomicLong();

    public RateLimitFilter(int requestsPerMinute, Clock clock, HandlerExceptionResolver resolver) {
        this.limit = requestsPerMinute;
        this.clock = clock;
        this.resolver = resolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator") || "OPTIONS".equals(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long now = clock.millis();
        long cleaned = lastCleanup.get();
        if (now - cleaned >= WINDOW_MILLIS && lastCleanup.compareAndSet(cleaned, now)) {
            // at most once per window: drop users whose window has passed
            windows.values().removeIf(w -> now - w.start() >= WINDOW_MILLIS);
        }
        Window window = windows.merge(key(request), new Window(now, 1),
                (old, fresh) -> now - old.start() >= WINDOW_MILLIS ? fresh : new Window(old.start(), old.count() + 1));
        if (window.count() > limit) {
            long retryAfter = Math.max(1, (window.start() + WINDOW_MILLIS - now + 999) / 1000);
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            resolver.resolveException(request, response, null, new EdgeException(HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMITED", "Too many requests. Try again later.", headers));
            return;
        }
        chain.doFilter(request, response);
    }

    private static String key(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
            return "user:" + auth.getName();
        }
        return "ip:" + request.getRemoteAddr();
    }
}
