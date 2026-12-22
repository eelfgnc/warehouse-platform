package com.wfp.warehouse.common.web;

import com.wfp.warehouse.common.security.CurrentUserProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/** Puts {@code userId} and {@code sellerId} in the logging context once the caller is authenticated (ADR-0012). */
public class UserContextLoggingFilter extends OncePerRequestFilter {

    private final CurrentUserProvider currentUser;

    public UserContextLoggingFilter(CurrentUserProvider currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var user = currentUser.current();
        user.ifPresent(u -> {
            MDC.put("userId", u.userId().toString());
            if (u.sellerId() != null) {
                MDC.put("sellerId", u.sellerId().toString());
            }
        });
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("userId");
            MDC.remove("sellerId");
        }
    }
}
