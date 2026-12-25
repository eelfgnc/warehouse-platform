# catalog-service

Manages each seller's products (see `architecture/services/catalog-service.md`). It is the **reference implementation** for cross-cutting concerns (ADR-0003). Later services copy the patterns below (no shared library in v1). Product create/list/view, update, deactivate/reactivate, the tracking-mode lock and the internal backfill endpoint (UC-CATALOG-001 to 006; `InboundShipmentListener` is the reference for a consumer) is the first business feature and the reference for a feature slice, see "Feature slice pattern" below.

| Item | Value |
|---|---|
| Package | `com.wfp.catalog` (technical code in `com.wfp.catalog.common`) |
| Stack | Java 25, Spring Boot 4.1.x, Maven (`mvnw`), PostgreSQL 18 + Flyway, Kafka, Keycloak JWT |
| Port | 8082 |
| Local defaults | database `catalog_db`, Kafka `localhost:9094`, realm `warehouse` (infra, issue #10) |
| Database roles | `catalog_owner` (Flyway only), `catalog_app` (runtime), ADR-0018 |

Kafka messages: the producer (outbox relay and dead letters) accepts 10 MB (`max.request.size`), like the broker in `infra/docker-compose.yml` (`architecture/services/events.md`).

## Run locally

Requires the infrastructure from `infra/` (PostgreSQL, Kafka, Keycloak) and `JAVA_HOME` pointing to JDK 25.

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

Runs unit tests and Testcontainers integration tests (needs Docker running; images `postgres:18`, `apache/kafka:4.1.0`), then the JaCoCo gate: **line coverage >= 75 %** (ADR-0013). Exclusions (main class, `*Config`, `*Properties`, `dto` packages, `*Request`/`*Response`) are defined in `pom.xml`; copy them unchanged.

Docker image: `docker build -t catalog-service .` (multi-stage, `eclipse-temurin:25-jre`, layered jar, non-root, JVM flags of ADR-0014 in `JAVA_OPTS`).

## Patterns later services must copy

Everything lives in `src/main/java/com/wfp/catalog/common/`. Copy the package, rename `catalog`/`/catalog-service`/`system:catalog-service`, `catalog_app` etc. to the new service.

| Concern | Classes | Rule |
|---|---|---|
| Lombok | `lombok.config`, `pom.xml` (dependency and `annotationProcessorPaths`), `Dockerfile` (copies `lombok.config`) | ADR-0019: only `@Getter` (entities), `@NoArgsConstructor` with an access level, `@RequiredArgsConstructor` and `@Slf4j`. `@Data`, `@Setter` and the others listed there fail the build. The order of `final` fields is the constructor order. Data classes stay records. |
| Migrations | `db/migration/V1__technical_tables.sql` | Flyway, applied files are never edited. Technical tables have exactly the ADR-0018 shape (no extra columns); take only the ones the service needs. The owner role grants DML to the app role (guarded `DO` block). Hibernate runs with `ddl-auto=validate`. |
| Security | `security/SecurityConfig`, `JwtAuthConverter`, `CurrentUser`, `CurrentUserProvider`, `WarehouseScope`, `Roles` | Stateless resource server. `roles` becomes `ROLE_*` (`SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`, `SERVICE`); check access per endpoint with `@PreAuthorize("hasRole('SELLER')")`. **Never trust identity headers.** Claims are parsed and validated once in `JwtAuthConverter`: a malformed `sub`/`seller_id`/`warehouse_ids`, or a seller token without `seller_id`, is a 401 problem. Get the caller with `currentUserProvider.require()`. Tenancy: for `isSeller()` callers use `requireSellerId()` (token only; 403 if missing) in every query and write. Warehouse data: always filter through `currentUser.warehouseScope()` (`ADMIN` is explicitly `UNRESTRICTED`; worker/manager = claim, empty = no access; others = none; `canAccess`, `intersect`), never by checking whether the claim is empty. `isService()` identifies the technical `SERVICE` caller for `/internal/**` (TL-4). |
| Errors | `error/GlobalExceptionHandler`, `ApiException`, `FieldViolation` | Every error is `application/problem+json` with `type` (`urn:wfp:problem:<code>`), `code`, `correlationId`, and `errors[]` for validation (TL-1): **body rule violations are `422 VALIDATION_FAILED`** with JSON paths (`lines[0].quantity`), also when `HandlerMethodValidationException` is raised because another parameter has a constraint; **invalid or missing path/query parameters and headers are `400 VALIDATION_FAILED`** with the parameter or header name as `field`; malformed JSON or wrong body types are `400 MALFORMED_REQUEST`. **Reading is strict** (`config/JacksonConfig`): no number-to-int truncation (`1.9`), no string-to-number (`"350"`), no number/boolean-to-text (`"sku": 12345`), no enum ordinals (`1`): all `400`.  There are two exceptions. First, `BigDecimal` accepts the api-conventions money amount as a decimal string (`"12.50"`; `"5"` for an integer stays `400`). Second, an **unknown string for an enum field** (`"BOX"`, `""`, `"1"`), which is a wrong value and returns `422 VALIDATION_FAILED` with `errors[].field` in Bean Validation path format (`items[1].mode`, `items[0].modes[1]`) and the allowed values in `message`; reading stops at the first bad value, so other field errors are not in that response. Malformed UUIDs and dates in a body stay `400`. Throw `ApiException.notFound/conflict/unprocessable/invalidParameter` or `new ApiException(status, code, detail, errors)` with a stable `UPPER_SNAKE` code. 413 is `FILE_TOO_LARGE`, 415 `UNSUPPORTED_MEDIA_TYPE` (TL-3). api-conventions has no dedicated 405/406 codes, so those keep their HTTP status with the generic `MALFORMED_REQUEST` (to be revisited if the conventions add codes). 401/403 from the security filters use the same handler. Unexpected errors are `500 INTERNAL_ERROR` without details. |
| Correlation, logs | `web/CorrelationContext`, `CorrelationIdFilter`, `UserContextLoggingFilter`; `application.yml` | JSON (ECS) logs with `traceId`, `spanId`, service name, `userId`, `sellerId`. The trace ID is the correlation ID (`X-Correlation-Id`, error bodies, audit, event `traceparent`). Never log tokens, passwords, buyer data. |
| Outbox | `outbox/OutboxPublisher`, `OutboxRelay`, `OutboxEvent` | Call `outboxPublisher.publish(new OutboundEvent(...))` **inside the business transaction** (it fails without one). It builds the complete CloudEvents envelope; the relay (every 500 ms) takes a **transaction-scoped advisory lock first, so only one instance relays at a time** (SKIP LOCKED alone would let later events overtake earlier ones; keep the lock when copying), publishes pending rows in `seq` order, stops at the first failure, and marks rows sent after the Kafka ack. While Kafka is down it backs off (max 30 s) and logs the stack trace once. Producer blocking is bounded (`max.block.ms`). Each record carries Kafka headers `traceparent` and `content-type: application/cloudevents+json`. At-least-once: consumers must deduplicate. |
| Inbox | `inbox/IdempotentConsumer`, `IncomingEvent`, `NonRetryableEventException`, `config/KafkaConsumerConfig` | Every `@KafkaListener` wraps its handler: `inbox.handle(topic, json, event -> ...)`. The event ID goes to `processed_event` in the handler's transaction; duplicates are skipped, failures roll everything back. The event's `traceparent` is put in the logging context during the handler, so logs and events written by the handler continue the trace. Our topics carry several event types, so name the one you consume: `inbox.handle(topic, json, "inbound.InboundShipmentSubmitted.v1", ShipmentSubmitted.class, (event, data) -> ...)`. The type must look like `<domain>.<EventName>.v<major>` (otherwise `IllegalArgumentException`), and every consumer needs a listener test that sends an event with the type name copied from `events.md` (a misspelled type would silently ignore every event). Other types are acknowledged and ignored before mapping: **no inbox row**, return value false. For several types use the plain `handle` with a `switch (event.type())` and `inbox.data(event, X.class)`; that writes one inbox row per event (also for types the `default` branch ignores). Mapping: unknown fields are ignored; an unknown enum value, wrong type or missing `data` is a `NonRetryableEventException`, so handlers need no try/catch. Required reference fields of an event record are checked in its compact constructor with `Objects.requireNonNull(lines, "lines")` (a missing field is otherwise `null` and would fail later as a retried `NullPointerException`). `KafkaConsumerConfig` also treats an unwrapped Jackson error (not an I/O one) as non-retryable and logs every dead-lettered record once at ERROR (topic, partition, offset, record key, `traceId` from the `traceparent` header, the class of the direct cause and of the root cause, e.g. `NonRetryableEventException` / `NullPointerException` for a missing field; never the payload or an exception message). Errors (TL-9): throw `NonRetryableEventException` for payloads that can never work (unparsable envelope, unknown enum value, impossible state): straight to `<topic>.dlt`, logged at ERROR; any other exception is transient: 3 attempts, then `<topic>.dlt`. A missing read-model row is transient (throw). Late events whose effect already happened are acknowledged and ignored by the handler, not dead-lettered. |
| Idempotency-Key | `idempotency/IdempotencyService`, `RequestHasher` | In a POST handler: `return idempotency.execute(userId, key, operationId, hasher.hash(operationId, path, body), () -> ResponseEntity.created(...).body(...))`. It claims the key, runs the operation in a transaction together with storing the 2xx response, replays a stored response, and releases the key on any 4xx/5xx or exception (see `TestController#idempotent` and `IdempotentEndpointIntegrationTest`). A null key (header optional) just runs the operation. A returned non-2xx response rolls the business writes back (like a thrown `ApiException`). **Secrets:** use the overload `execute(..., operation, storedBody)`, where `storedBody` maps the response body to what is stored and replayed (ADR-0018 6.3); for example warehouse-service drops `temporaryPassword`, so the first response contains it and a replay does not (`IdempotentEndpointIntegrationTest`). The key must be a UUID of at most 64 characters, otherwise `400 VALIDATION_FAILED` with `errors[].field = "Idempotency-Key"`. Different request with the same key is `422 IDEMPOTENCY_KEY_REUSED`; key still running is `409 IDEMPOTENCY_KEY_IN_PROGRESS` (rows older than 60 s are taken over). Retention 24 h. |
| Audit | `audit/AuditEventPublisher` | `record(action, resourceType, resourceId, sellerId, details)` for the authenticated actor, `recordAsSystem(...)` for jobs and event handlers (`system:<service>`, role `SYSTEM`). Written to the outbox in the business transaction, topic `audit.events`. `details`: small, no secrets. |
| Retention | `retention/RetentionJob` | Daily purge: sent outbox rows 7 days, inbox rows 30 days, expired idempotency rows. |
| IDs, time | `util/Ids`, `config/ClockConfig` | UUIDv7 generated in the application. Inject `Clock`; instants are UTC. |
| OpenAPI | `config/OpenApiConfig`, `openapi.json`, `OpenApiDriftTest` | The generated document must equal the committed `openapi.json`. After an intended API change run `./mvnw test -Dtest=OpenApiDriftTest -Dopenapi.update=true` and commit the diff. Give every operation a stable `operationId` and one tag per resource, `produces = application/json`, mark non-null response fields `requiredMode = REQUIRED`, and document the error responses with `ProblemResponse` (`application/problem+json`). Timestamps are always `...T..:..:..sss'Z'` with three fraction digits (`util/Timestamps`, Jackson serializer in `JacksonConfig`; api-conventions section 8) in responses and events. Only `/api/**` and `/internal/**` are documented. |

## Feature slice pattern (`com.wfp.catalog.product`)

Copy this shape for the business code of a service; `product/` is the example.

| Part | Rule |
|---|---|
| Layers | `ProductController` (HTTP, `@PreAuthorize`, `operationId`, tag) -> `ProductService` (`@Transactional`, business rules) -> `ProductRepository` / `ProductQueryRepository`. Entity `Product`; DTOs in `dto/` (`*Request`, `*Response`, event `ProductSnapshot`). The controller never returns an entity. |
| Create | The controller wraps the call in `idempotency.execute(userId, key, op, hasher.hash(op, path, json.writeValueAsString(request)), () -> created(...))`. The service writes the row, `outbox.publish(...)` and `audit.record(...)` in one transaction. |
| Tenancy | **Every** operation (create, get and list) receives the `CurrentUser` and the service decides, never the controller: by `currentUser.isSeller()`: sellers use `requireSellerId()` (token only; a `sellerId` parameter is ignored on reads, a differing one in a write body is `422`), staff see all. A foreign seller's resource is `404`, never `403`. |
| Unique business keys | The database unique index decides (`uq_product_seller_sku`). The service flushes inside the transaction (`saveAndFlush`) and translates the violation of that index to `409 DUPLICATE_SKU`; an application pre-check is only a shortcut. Concurrent creates are tested. |
| Lists | `page` (default 0), `size` (default 20, `@Max(100)`) and filters are validated by Bean Validation / type conversion (`400 VALIDATION_FAILED`); `page` is capped (`@Max(21474836)`, so `page * size` cannot overflow; otherwise a `500`); booleans (wrapper and primitive) are exactly `true`/`false` (case and blanks matter) (`web/StrictBooleanBinding`); free-text parameters carry `@NoNul` (also on list elements: `List<@NoNul String>`). `sort` is read from the raw request (Spring would split `sku,asc` at the comma) and parsed against a whitelist (`ProductSort`); the entity ID is always the last sort key. Free text is a LIKE with escaped wildcards, with `lower()` applied by the database on both sides and the text always a **bound parameter** (`HibernateCriteriaBuilder.value(...)`, never `cb.literal`, which writes user text into the SQL, its logs and error messages). Binding alone would lose the trigram index: after 5 executions PostgreSQL may use a generic plan that cannot use it for an unknown pattern (about 5x slower), so the datasource sets `plan_cache_mode = force_custom_plan` through `hikari.connection-init-sql` (`ProductSearchSqlIntegrationTest` checks both); copy that setting with the query. Java and PostgreSQL lower-case some characters differently, so the database also enforces uniqueness. A barcode condition is added to `q` only for 8/12/13/14 digit input, so the trigram index can serve text searches. The result is a `PagedModel`. |
| Validation | Trim in the request record's compact constructor so validation sees the trimmed value; free text fields carry `@NoNul` (`validation/NoNul`): U+0000 cannot be stored in PostgreSQL text and would be a `500`; custom constraints (`@Gtin`) in the feature package. |
| Event payload | A record (`ProductSnapshot`) with `occurredAt` as an ISO string; `null` fields are omitted. |

## Testing patterns

- `support/IntegrationTestBase`: full application with real PostgreSQL (owner + app roles, as in production) and Kafka via Testcontainers, started once per test JVM.
- `support/TestTokens` + `TestSecurityConfig`: signed JWTs with `roles`, `seller_id`, `warehouse_ids`; the Keycloak decoder is replaced in tests.
- `support/TestController`: test-only endpoints to exercise security and error handling. They are not part of the OpenAPI contract.
- Use `KafkaTestSupport` to assert what was published; test consumers with example events (`support/CloudEvents`, shapes from `architecture/services/events.md`), including duplicate delivery.

## Compose profile `catalog`

Defined in `infra/docker-compose.yml` (profiles `catalog` and `apps`), from the repository root:

```
cp infra/.env.example infra/.env      # once; gitignored
docker compose -f infra/docker-compose.yml --profile catalog up -d --build --wait
docker compose -f infra/docker-compose.yml --profile "*" down -v   # without --profile the service container keeps running
```

It builds this folder, starts PostgreSQL, Kafka and Keycloak first (healthy), and publishes port 8082 (`CATALOG_HOST_PORT`). `mem_limit` is 384 MB. Inside Docker the service uses `CATALOG_DB_URL=jdbc:postgresql://postgres:5432/catalog_db` (roles `catalog_app` / `catalog_owner`, passwords from `.env`) and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`.

Token validation: `KEYCLOAK_ISSUER_URI` stays `http://localhost:8180/realms/warehouse` (the `iss` of every token) and **is still validated**; only the signing keys are fetched from `http://keycloak:8180/realms/warehouse/protocol/openid-connect/certs` through `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI`. With this property set, Spring Boot does not use issuer discovery but still adds the issuer check.

The health check is a `bash` TCP probe of `/actuator/health/readiness` (the image has no `curl`; `sh` is dash without `/dev/tcp`, so the check calls `bash`). Without a token, `/api/**` returns 401; an authenticated request to an unknown path returns 404 problem+json, which shows the token passed authentication.

## Deliberate choices

- `pg_trgm` and the `product` table are not in `V1`; `V2__product.sql` adds them.
- Scheduled jobs (relay, retention) are plain `@Scheduled`; the relay is safe with several instances through the advisory lock (see the Outbox row).
