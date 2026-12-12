# catalog-service

Manages each seller's products (see `architecture/services/catalog-service.md`). This first issue contains only the **technical skeleton**: it is the **reference implementation** for cross-cutting concerns (ADR-0003). Later services copy the patterns below (no shared library in v1). There are **no product endpoints or tables yet**; they come from the UC-CATALOG issues.

| Item | Value |
|---|---|
| Package | `com.wfp.catalog` (technical code in `com.wfp.catalog.common`) |
| Stack | Java 25, Spring Boot 4.1.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8082 |
| Database roles | `catalog_owner` (Flyway only), `catalog_app` (runtime), ADR-0018 |

## Run locally

Requires the infrastructure from `infra/` (issue #10: PostgreSQL, Kafka, Keycloak) and `JAVA_HOME` pointing to JDK 25.

```
cp .env.example .env        # fill in the passwords, load the variables into your shell / IDE run config
./mvnw spring-boot:run      # Windows: .\mvnw.cmd spring-boot:run
```

All settings are environment variables with local defaults (`src/main/resources/application.yml`; list in `.env.example`). Passwords have no default.
Health: `/actuator/health/liveness`, `/actuator/health/readiness`. OpenAPI: `/v3/api-docs`. Metrics: `/actuator/prometheus`.

## Build and test

```
./mvnw verify
```

Runs unit tests and Testcontainers integration tests (needs Docker running; images `postgres:18`, `apache/kafka:4.0.0`), then the JaCoCo gate: **line coverage >= 75 %** (ADR-0013). Exclusions (main class, `*Config`, `*Properties`, `dto` packages, `*Request`/`*Response`) are defined in `pom.xml`; copy them unchanged.

Docker image: `docker build -t catalog-service .` (multi-stage, `eclipse-temurin:25-jre`, layered jar, non-root, JVM flags of ADR-0014 in `JAVA_OPTS`).

## Patterns later services must copy

Everything lives in `src/main/java/com/wfp/catalog/common/`. Copy the package, rename `catalog`/`/catalog-service`/`system:catalog-service`, `catalog_app` etc. to the new service.

| Concern | Classes | Rule |
|---|---|---|
| Migrations | `db/migration/V1__technical_tables.sql` | Flyway, applied files are never edited. Technical tables have exactly the ADR-0018 shape (no extra columns); take only the ones the service needs. The owner role grants DML to the app role (guarded `DO` block). Hibernate runs with `ddl-auto=validate`. |
| Security | `security/SecurityConfig`, `JwtAuthConverter`, `CurrentUser`, `CurrentUserProvider`, `Roles` | Stateless resource server. `roles` claim becomes `ROLE_*`; check access per endpoint with `@PreAuthorize("hasRole('SELLER')")`. **Never trust identity headers.** Get the caller with `currentUserProvider.require()`: `userId` (`sub`), `sellerId` (`seller_id`), `roles`, `warehouseIds` (`warehouse_ids`). For `SELLER` callers use `sellerId()` from the token for every query and write (`isSeller()`); `ADMIN` wins over other roles. |
| Errors | `error/GlobalExceptionHandler`, `ApiException` | Every error is `application/problem+json` with `type` (`urn:wfp:problem:<code>`), `code`, `correlationId`, and `errors[]` for validation. Throw `ApiException.notFound/conflict/unprocessable(code, detail)` or `new ApiException(status, code, detail)` with a stable `UPPER_SNAKE` code. Body validation fails with `422 VALIDATION_FAILED`, bad parameters and malformed JSON with `400`. 401/403 from the security filters use the same handler. Unexpected errors are `500 INTERNAL_ERROR` without details. |
| Correlation, logs | `web/CorrelationContext`, `CorrelationIdFilter`, `UserContextLoggingFilter`; `application.yml` | JSON (ECS) logs with `traceId`, `spanId`, service name, `userId`, `sellerId`. The trace ID is the correlation ID (`X-Correlation-Id`, error bodies, audit, event `traceparent`). Never log tokens, passwords, buyer data. |
| Outbox | `outbox/OutboxPublisher`, `OutboxRelay`, `OutboxEvent` | Call `outboxPublisher.publish(new OutboundEvent(...))` **inside the business transaction** (it fails without one). It builds the complete CloudEvents envelope; the relay (every 500 ms) publishes pending rows in `seq` order, `FOR UPDATE SKIP LOCKED`, stops at the first failure, and marks rows sent after the Kafka ack. At-least-once: consumers must deduplicate. |
| Inbox | `inbox/IdempotentConsumer`, `IncomingEvent`, `config/KafkaConsumerConfig` | Every `@KafkaListener` wraps its handler: `inbox.handle(topic, json, event -> ...)`. The event ID goes to `processed_event` in the handler's transaction; duplicates are skipped, failures roll everything back. Failing records are retried 3 times, then go to `<topic>.dlt`. A missing read-model row is a retryable error (throw). |
| Idempotency-Key | `idempotency/IdempotencyService`, `RequestHasher` | In a POST: `hash = hasher.hash(operationId, path, body)`; `begin(callerId, key, operationId, hash)` returns `Proceed` (run the operation; call `complete(...)` with the 2xx response as the last step of the business transaction) or `Replay` (return the stored response). On 4xx/5xx call `abandon(...)`. Different request with the same key is `422 IDEMPOTENCY_KEY_REUSED`; key still running is `409 IDEMPOTENCY_KEY_IN_PROGRESS` (rows older than 60 s are taken over). Retention 24 h. |
| Audit | `audit/AuditEventPublisher` | `record(action, resourceType, resourceId, sellerId, details)` for the authenticated actor, `recordAsSystem(...)` for jobs and event handlers (`system:<service>`, role `SYSTEM`). Written to the outbox in the business transaction, topic `audit.events`. `details`: small, no secrets. |
| Retention | `retention/RetentionJob` | Daily purge: sent outbox rows 7 days, inbox rows 30 days, expired idempotency rows. |
| IDs, time | `util/Ids`, `config/ClockConfig` | UUIDv7 generated in the application. Inject `Clock`; instants are UTC. |
| OpenAPI | `config/OpenApiConfig`, `openapi.json`, `OpenApiDriftTest` | The generated document must equal the committed `openapi.json`. After an intended API change run `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true` and commit the diff. Give every operation a stable `operationId` and one tag per resource. Only `/api/**` and `/internal/**` are documented. |

## Testing patterns

- `support/IntegrationTestBase`: full application with real PostgreSQL (owner + app roles, as in production) and Kafka via Testcontainers, started once per test JVM.
- `support/TestTokens` + `TestSecurityConfig`: signed JWTs with `roles`, `seller_id`, `warehouse_ids`; the Keycloak decoder is replaced in tests.
- `support/TestController`: test-only endpoints to exercise security and error handling. They are not part of the OpenAPI contract.
- Use `KafkaTestSupport` to assert what was published; test consumers with example events (`support/CloudEvents`, shapes from `architecture/services/events.md`), including duplicate delivery.

## Compose profile (for issue #10)

Not part of this PR. Once the infra compose file exists, add a `catalog` profile that builds `services/catalog-service`, publishes no host port other than 8082, sets `mem_limit: 384m`, depends on PostgreSQL, Kafka and Keycloak being healthy, and passes `CATALOG_DB_URL` (`jdbc:postgresql://postgres:5432/catalog`), the two role credentials, `KAFKA_BOOTSTRAP_SERVERS`, `KEYCLOAK_ISSUER_URI`. The init script must create the `catalog` database, `catalog_owner` (owns database and `public` schema) and `catalog_app` (ADR-0018 decision 7). The image has no `curl`; use a TCP or `java`-based health check on `/actuator/health/readiness`.

## Deliberate choices

- `pg_trgm` and the `product` table are not in `V1`; the first product migration adds them.
- Scheduled jobs (relay, retention) are plain `@Scheduled`; the relay is safe with several instances through row locks.
