# ADR 0009: API gateway and edge: Spring Cloud Gateway Server Web MVC, static routing, no service discovery

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

The browser needs one entry point instead of knowing every service's address. Cross-cutting edge concerns: routing, token validation (ADR-0008), CORS, request size limits, rate limiting, and creating the trace/correlation context (ADR-0012). Locally all services run in Docker Compose, which already provides DNS names (`inventory-service:8080`). The `gateway/` folder is reserved in the repository.

## Options

### Option 1: Spring Cloud Gateway Server Web MVC (2025.1 "Oakwood", starter `spring-cloud-starter-gateway-server-webmvc`)
- **Pros:** Same servlet/blocking programming model as the services (works well with Java 25 virtual threads); Java/Spring configuration the team already uses; built-in OAuth2 resource server, CORS, retry, Bucket4j-based rate limiting filter.
- **Cons:** One more JVM (~250–350 MB); fewer filters than the WebFlux variant.

### Option 2: Spring Cloud Gateway Server WebFlux
- **Pros:** Most mature and feature-rich variant; Redis-backed rate limiter.
- **Cons:** Reactive programming model differs from all other services, adding a learning detour.

### Option 3: Reverse proxy (NGINX / Traefik / Envoy)
- **Pros:** Very light (~20–50 MB); fast.
- **Cons:** JWT validation and custom logic need plugins or separate config languages; less to learn about Spring in a Spring project.

### Option 4: No gateway (frontend dev-server proxy straight to services)
- **Pros:** Nothing extra to run.
- **Cons:** No single place for edge security; does not reflect a real system.

Service discovery:
- **Docker Compose DNS + static routes (chosen):** zero extra components.
- **Eureka / Consul:** dynamic registration and client-side load balancing, but another container and concept with no benefit while each service runs as one instance.

## Decision

**Option 1** with static routes and **no service discovery**.
- Public API base path `/api/v1/...`. Each top-level resource path is owned by exactly one service (defined in phase 2); the gateway maps path prefixes to `http://<service>:8080` from configuration. Service hosts are environment variables so the same config works for services run from the IDE (`localhost:<port>`).
- Gateway responsibilities: JWT validation, CORS, request body size limit (default 10 MB, aligned with ADR-0011), generation of the trace context and `X-Correlation-Id` response header, access log. Rate limiting (per user, in-memory) is configured but generous in v1.
- The gateway contains **no business logic** and does not aggregate responses.
- CORS: allowed origins come from configuration (local frontend origin only); in local development the frontend dev server proxies `/api` to the gateway, so the browser sees a single origin.
- Services are not exposed to the host network except when explicitly needed for debugging.

## Consequences

- **Positive:** One secure entry point; consistent stack; simple, explicit routing.
- **Negative / accepted risks:** Extra JVM; static routes must be updated when services are added.
- **Revisit when:** Services run with several instances (then use a platform such as Kubernetes services or add discovery), or a backend-for-frontend is needed (ADR-0008).

## Open questions

- None.
