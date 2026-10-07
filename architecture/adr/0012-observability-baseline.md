# ADR 0012: Observability baseline: structured logs and trace propagation now, metrics/tracing backends on demand

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

In a distributed system one user action touches the gateway, several services and Kafka. Without correlation it is impossible to follow a request or an event chain. The business design lists Prometheus/Grafana as "future". Local memory is limited (ADR-0014), so heavy observability stacks must not be always on.

## Options

### Option 1: Logs only (plain text)
- **Pros:** Nothing to set up.
- **Cons:** Cannot follow a request across services; hard to search.

### Option 2: Baseline in every service now, backends optional (chosen)
Structured logs + trace context propagation + health and metrics endpoints in every service; a Grafana/Prometheus/Tempo/Loki stack only started on demand.
- **Pros:** Cheap; correlation works from day one; adding dashboards later needs no code change.
- **Cons:** Without the optional stack, correlation is done by searching logs for a trace ID.

### Option 3: Full stack always on (Prometheus, Grafana, Tempo, Loki, collector)
- **Pros:** Best visibility.
- **Cons:** Roughly 1 GB+ extra memory permanently; setup effort before any business feature exists.

## Decision

**Option 2.**
- **Logging:** Spring Boot structured console logging in JSON (`logging.structured.format.console=ecs`), always including `traceId`, `spanId`, service name and, when known, `userId`/`sellerId`. Never log tokens, passwords or full recipient addresses/phone numbers.
- **Tracing / correlation:** Micrometer Tracing with the OpenTelemetry bridge (managed by Spring Boot 4) and **W3C Trace Context** (`traceparent`) propagated over HTTP and Kafka headers (and the CloudEvents `traceparent` attribute, ADR-0006). The gateway starts the trace; the trace ID is the **correlation ID**, returned to clients as `X-Correlation-Id` and included in error responses (`architecture/api-conventions.md`). Export of spans is disabled by default (sampling configurable).
- **Health:** Spring Boot Actuator `/actuator/health/liveness` and `/actuator/health/readiness` in every service; Docker Compose health checks use them. Only `health`, `info` and `prometheus` endpoints are exposed, and not through the gateway.
- **Metrics:** Micrometer with the Prometheus registry at `/actuator/prometheus`.
- **Optional stack:** a Compose profile `observability` running the single-container `grafana/otel-lgtm` image (OpenTelemetry collector, Prometheus, Tempo, Loki, Grafana); services export to it when the profile's environment variables are set.
- **Audit logging** is a business feature, not technical logging (ADR-0015).

## Consequences

- **Positive:** Every log line of a request/event chain shares one trace ID; dashboards and traces can be switched on without code changes.
- **Negative / accepted risks:** Without the optional stack, analysis is via `docker compose logs` and searching for the trace ID.
- **Revisit when:** Debugging cross-service problems via logs becomes slow (enable the profile by default), or moving to a shared environment.

## Open questions

- None.
