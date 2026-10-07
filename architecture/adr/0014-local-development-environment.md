# ADR 0014: Local development environment: Docker Compose with profiles and per-container memory limits

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

The whole system must run on a single Windows laptop with Docker Desktop (WSL 2 backend). Many JVMs plus Kafka and Keycloak can exhaust memory quickly. Developers (and agents) usually work on **one** service at a time and need the rest of the system only as a background. Machine-wide settings (including Docker Desktop's global memory allowance) are not changed by the project.

## Options

### Option 1: One Compose file, everything always on
- **Pros:** Simple.
- **Cons:** Highest memory use; slow start; wasteful when working on one service.

### Option 2: Compose with profiles + run the service under development from the IDE/`mvnw` (chosen)
- **Pros:** Start only what is needed; fast edit–run cycle for the active service; predictable memory.
- **Cons:** Developers must know which profiles a workflow needs.

### Option 3: Local Kubernetes (kind, minikube, k3d)
- **Pros:** Closer to production.
- **Cons:** Extra overhead and learning load now; Kubernetes is explicitly "later" in the business design.

## Decision

**Option 2.** All Compose files live in `infra/`.
- **Infrastructure** (no profile, always started): PostgreSQL 18, Kafka 4.x (single KRaft node), Keycloak 26.x (realm imported from `infra/`), MinIO (pinned image, ADR-0011; SeaweedFS is the documented drop-in replacement).
- **Profiles:** one per service (named after it), `gateway`, `apps` (all services + gateway), `tools` (Kafka UI, e.g. `kafbat/kafka-ui`), `observability` (ADR-0012). Example: `docker compose --profile gateway --profile inventory up -d`.
- The service being worked on runs **outside Docker** (`mvnw spring-boot:run` or IDE) against the infrastructure ports published on `localhost`; the frontend runs with the Vite dev server (`npm run dev`), not in Docker.
- **Memory limits** (`mem_limit` per container) and caps:

  | Container | Limit | Notes |
  |---|---|---|
  | PostgreSQL | 256 MB | all service databases + Keycloak database |
  | Kafka | 768 MB | heap `-Xmx512m` |
  | Keycloak | 768 MB | heap capped via its JVM options |
  | MinIO | 256 MB | |
  | Gateway | 384 MB | |
  | Each service | 384 MB | |
  | Optional: Kafka UI / observability | ~300 MB / ~1 GB | only when the profile is used |

  Estimate: infrastructure ≈ 2 GB, gateway + 8 services ≈ 3.5 GB, total ≈ 5.5 GB with everything on; typical work (infra + gateway + 2–3 services) ≈ 3–3.5 GB.
- **Target machine:** a 16 GB laptop with **8 GB allotted to Docker Desktop** (set by the product owner; the project never changes this machine-wide setting). The full stack (≈ 5.5 GB) plus one optional profile (≈ 1 GB) stays within 8 GB, leaving headroom for Testcontainers runs. This budget is why ADR-0004 limits v1 to about 8 backend services; adding services beyond that requires revisiting this ADR.
- **JVM settings for services in containers:** `-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k`; virtual threads enabled (`spring.threads.virtual.enabled=true`). Java 25's AOT cache can be added later to speed up start-up.
- **Images:** multi-stage `Dockerfile` per service on `eclipse-temurin:25-jre`, using Spring Boot's layered/extracted jar for fast rebuilds (Cloud Native Buildpacks were considered but are slower and download more on Windows).
- Data in named Docker volumes (not Windows bind mounts, which are slow). Secrets in an untracked `.env` file; `.env.example` holds sample values. Ports: gateway `8080` on the host; services get fixed host ports (`8081`, `8082`, ...) assigned in phase 2 for running from the IDE.
- `.gitattributes` enforces LF for `mvnw` and shell scripts so containers and CI work on files checked out on Windows.

## Consequences

- **Positive:** The full system fits in roughly 6 GB; daily work needs about half; one command per scenario.
- **Negative / accepted risks:** Tight limits can cause out-of-memory restarts that must be tuned; services run outside Docker differ slightly from containerized ones (host names come from environment variables).
- **Revisit when:** Limits cause frequent restarts, or deployment to a shared environment/Kubernetes starts.

## Open questions

- None. (Product owner confirmed: 16 GB laptop, 8 GB for Docker Desktop, configured by the product owner.)
