# gateway

API gateway (ADR-0009): Spring Cloud Gateway Server Web MVC, static routes, no service discovery, no business logic.
Standalone Maven project (ADR-0003); Java 25, Spring Boot 4.1.x, Spring Cloud 2025.1.x.

## What it does

- Routes `/api/v1/...` by path prefix to the eight services (`application.yml`, prefixes from
  `architecture/services/README.md`). Service URLs come from `<SERVICE>_SERVICE_URL` environment variables
  (defaults `http://localhost:8081`..`8088`; see `.env.example`). `/internal/**` is never routed.
- Validates the JWT (signature, expiry, issuer, audience `gateway`) and answers `401` problem details for a missing or
  invalid token. No role decisions: the token is forwarded unchanged and each service authorizes for itself.
- CORS for the configured origins (`GATEWAY_CORS_ALLOWED_ORIGINS`, default `http://localhost:5173`).
- Starts the trace: `X-Correlation-Id` on every response (the trace ID) and a `traceparent` plus `X-Correlation-Id`
  forwarded to the service. Any incoming `traceparent` is dropped; the gateway always starts a new trace.
- Request size limit (`GATEWAY_MAX_REQUEST_SIZE`, default 11 MB = 10 MiB plus multipart overhead; declared and streamed (chunked) bodies) -> `413 FILE_TOO_LARGE`.
- In-memory rate limit per user (`GATEWAY_RATE_LIMIT_PER_MINUTE`, default 600) -> `429 RATE_LIMITED` + `Retry-After`.
- Access log line per request; JSON (ECS) logs; actuator (`health`, `info`, `prometheus`) only on the management port `MANAGEMENT_SERVER_PORT` (9080, not published by compose).
- Micrometer Tracing (OpenTelemetry bridge): the gateway starts the trace itself (incoming `traceparent`, `X-Correlation-Id` and `X-User-Id`/`X-Seller-Id`/`X-Warehouse-Id` headers are dropped); sampling `TRACING_SAMPLING_PROBABILITY` (default 0.0).
- Timeouts towards services: `GATEWAY_BACKEND_CONNECT_TIMEOUT` (2s) and `GATEWAY_BACKEND_READ_TIMEOUT` (30s) -> `503 SERVICE_UNAVAILABLE` with `Retry-After`.
- Edge errors are RFC 9457 problem details (`code`, `correlationId`); a service that cannot be reached gives
  `503 SERVICE_UNAVAILABLE`. Service responses, including their errors, pass through untouched.

## Run and test

```
.\mvnw.cmd verify        # Windows; ./mvnw verify elsewhere (tests use stub servers, no Docker needed)
.\mvnw.cmd spring-boot:run
docker compose -f infra/docker-compose.yml --profile gateway up -d --build   # from the repo root, see infra/README.md
```
