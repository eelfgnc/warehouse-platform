# CLAUDE.md — Project Rules

This file holds the shared rules for **every agent** working in this repository (the main session and all subagents). It is loaded automatically in every session. Rule changes go through a PR.

## Project

**Warehouse Fulfillment Platform**: a WMS + fulfillment platform where online sellers store inventory in a warehouse and fulfill orders from external marketplaces (Amazon, Etsy, Shopify…). It is **not** a marketplace; payments, customer accounts and accounting are out of scope.

## Fixed technical decisions

| Topic | Decision |
|---|---|
| Architecture | Microservices, **monorepo** |
| Backend | Java **25**, Spring Boot, Maven (`mvnw` in every service) |
| Frontend | React + TypeScript, Node **22.23.3** (`.nvmrc`) |
| Infrastructure | Docker Compose (local) |
| CI | GitHub Actions |

Everything else (service list, communication model, authentication…) is decided in ADRs under `architecture/adr/`. **If there is no ADR, the decision has not been made — agents must not decide on their own; ask the orchestrator.**

## Environment rules

- **Never change machine-wide settings** (PATH, global Node/Java version, global packages). Java 25 is picked up via `JAVA_HOME`; the Node version from `.nvmrc` is added to PATH only for the running process (never via `nvm use`).
- `java -version` in a terminal may print a different version; that is expected — builds use `JAVA_HOME`.
- Machine-specific paths and commands live in `CLAUDE.local.md` (gitignored). Never commit personal information (local paths, user names, e-mail addresses) to tracked files.

## Repository layout

| Path | Contents | In git? |
|---|---|---|
| `docs/` | Product owner's business documents (vision, scope) | **No** (local only) |
| `instructions/` | Personal tool notes | **No** |
| `architecture/adr/` | Architecture Decision Records | Yes |
| `architecture/services/` | Service definitions: responsibility, API, events | Yes |
| `architecture/database/` | Per-service data model (ERD) | Yes |
| `architecture/use-cases/` | `UC-<MODULE>-NNN` use cases | Yes |
| `planning/issue-queue.md` | Implementation order and automation protocol | Yes |
| `planning/epics/` | Source texts for epics and sub-tasks | Yes |
| `services/<name>-service/` | Backend services | Yes |
| `gateway/` | API Gateway | Yes |
| `frontend/` | Web application | Yes |
| `infra/` | docker-compose and infrastructure | Yes |

Because `docs/` is not in git, **it does not exist in worktrees**. Development agents must not depend on `docs/`: every business rule they need must already be captured in `architecture/` documents and in issues.

## Team and process

Roles are defined under `.claude/agents/`. The main session acts as **orchestrator (tech lead)**: it hands work to agents, merges their outputs and reports to the product owner. The product owner (the user) approves at every 🟢 gate; no phase starts without that approval.

```
[1] Architecture  architect          → architecture/adr/            🟢 approve
[2] Services      service-designer   → architecture/services/       🟢 approve
[3] Data model    db-designer (parallel, one per service)            🟢 approve
[4] Use cases     planner            → architecture/use-cases/      🟢 approve
[5] Planning      planner            → planning/ + GitHub issues    🟢 prioritize
[6] Development   backend-dev / frontend-dev (in worktrees, parallel)
[7] Review        reviewer + qa → PR comments                       🟢 merge
```

No code is written in design phases (1–5). Each phase builds on the approved output of the previous one; if a conflict is found, the earlier document is not edited — report it to the orchestrator.

## Git and GitHub rules

- No direct commits/pushes to `main`. Every change goes branch → PR → merged by the product owner.
- Branch name: `<type>/<issue-no>-<short-name>` (e.g. `feature/12-product-crud`, `docs/3-service-catalog`). Omit the number if there is no issue.
- Commit messages: Conventional Commits — `feat(inventory): reserve stock on order created`.
- A PR resolves exactly **one issue** and its description contains `Closes #<no>`.
- If tests/lint fail or a product decision is unclear, **do not open a PR**; comment on the issue instead.
- Never commit secrets, passwords or tokens; put sample values in `.env.example`.

## Language

**Everything is in English**: documents, issues, PR titles and descriptions, review comments, code, identifiers, commit messages and user-facing UI text.

## Domain glossary and core business rules

- **Seller**: owns products and inventory. The **Buyer** never logs in; they are only recipient data (there is no separate Customer entity).
- **Product**: belongs to exactly one seller. Tracking mode is `QUANTITY` or `SERIALIZED`.
- **Inbound Shipment**: a shipment a seller sends to the warehouse; may contain multiple **Packages**.
- Every inbound shipment passes **Receiving → Inspection → Put Away** in that order. Only items accepted in inspection enter inventory; rejected items go to quarantine.
- **Inventory** is warehouse-specific. QUANTITY: `onHand`, `available`, `reserved`. SERIALIZED: per-unit status (AVAILABLE, RESERVED, PICKED, PACKED, SHIPPED…).
- **Fulfillment Order**: a shipping request a seller creates after a sale on an external marketplace. Stock is **reserved** before shipping; physical stock decreases after **Picking**.
- **Task**: an operation performed by a warehouse worker (Receiving, Inspection, Put Away, Picking, Packing).
- Every critical action is written to the audit log.
