# Architecture Documents

Outputs of the design phases. Each phase builds on the **approved** output of the previous one.

| Phase | Folder / file | Produced by | Status |
|---|---|---|---|
| 1. Architecture decisions | [`adr/`](adr/) | `architect` | Done (approved by product owner) |
| 2. Service design | [`services/`](services/): [`README.md`](services/README.md) (service map), [`events.md`](services/events.md) (event catalog) | `service-designer` | Done (approved by product owner) |
| 3. Data model | [`database/`](database/) | `db-designer` | Done (approved by product owner); conventions in ADR-0018 |
| 4. Use cases | [`use-cases/`](use-cases/): [`README.md`](use-cases/README.md) (module index), [`phase-4-decisions.md`](use-cases/phase-4-decisions.md) | `planner` | Draft (PR open) |

Additional documents (created in phase 1):
- [`overview.md`](overview.md): system context diagram
- [`api-conventions.md`](api-conventions.md): URL, versioning, error format, pagination and authentication rules

## Architecture Decision Records

| No. | Title | Status |
|---|---|---|
| [0001](adr/0001-record-architecture-decisions.md) | Record architecture decisions as ADRs | Accepted |
| [0002](adr/0002-microservices-in-a-monorepo.md) | Microservice architecture in a monorepo with a fixed baseline stack | Accepted |
| [0003](adr/0003-repository-layout-build-and-versions.md) | Repository layout, build structure and version baseline | Accepted |
| [0004](adr/0004-service-decomposition-principles.md) | Service decomposition principles | Accepted |
| [0005](adr/0005-inter-service-communication.md) | Inter-service communication: REST for queries and commands, Kafka events for business facts | Accepted |
| [0006](adr/0006-reliable-event-publishing-and-consumption.md) | Reliable messaging: transactional outbox, idempotent consumers, CloudEvents JSON envelope | Accepted |
| [0007](adr/0007-data-ownership-and-persistence.md) | Data ownership and persistence: database per service on PostgreSQL with Flyway | Accepted (partially superseded by ADR-0018: database roles) |
| [0008](adr/0008-authentication-and-authorization.md) | Authentication and authorization: Keycloak (OIDC/JWT), role-based access, seller tenancy | Accepted (partially superseded by ADR-0017: staff warehouse scope and staff management) |
| [0009](adr/0009-api-gateway-and-edge.md) | API gateway and edge: Spring Cloud Gateway Server Web MVC, static routing, no service discovery | Accepted |
| [0010](adr/0010-frontend-architecture.md) | Frontend architecture: one React SPA with role-based areas, Vite, generated OpenAPI client | Accepted (UI component library in ADR-0016) |
| [0011](adr/0011-file-and-attachment-storage.md) | File and attachment storage: S3 API, pinned MinIO image locally, files referenced by attachment ID | Accepted |
| [0012](adr/0012-observability-baseline.md) | Observability baseline: structured logs and trace propagation now, metrics/tracing backends on demand | Accepted |
| [0013](adr/0013-testing-strategy-and-ci-quality-gates.md) | Testing strategy and CI quality gates | Accepted |
| [0014](adr/0014-local-development-environment.md) | Local development environment: Docker Compose with profiles and per-container memory limits | Accepted |
| [0015](adr/0015-audit-logging.md) | Audit logging via audit events through the transactional outbox | Accepted |
| [0016](adr/0016-ui-component-library.md) | UI component library: Mantine 9 with mantine-datatable and @mantine/form | Accepted |
| [0017](adr/0017-warehouse-scoped-staff-and-staff-management.md) | Warehouse-scoped staff, staff account management in the application, warehouses invisible to sellers | Accepted |
| [0018](adr/0018-data-and-persistence-conventions.md) | Data and persistence conventions shared by all services | Accepted |
| [0019](adr/0019-lombok-in-backend-services.md) | Lombok in the backend services, limited to an allowlist of annotations | Accepted |
