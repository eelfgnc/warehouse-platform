package com.wfp.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Edge settings of ADR-0009 (CORS, request size limit, per-user rate limit). */
@ConfigurationProperties("gateway")
public record GatewayProperties(Cors cors, DataSize maxRequestSize, RateLimit rateLimit) {

    public record Cors(List<String> allowedOrigins) {
    }

    /** In-memory fixed window per user; generous in v1. */
    public record RateLimit(boolean enabled, int requestsPerMinute) {
    }
}
