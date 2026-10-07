# ADR 0001: Record architecture decisions as ADRs

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

This project is built by a team of AI agents working in parallel, often in separate git worktrees where the product owner's business documents (`docs/`) are not available. Agents need one durable, reviewable place that tells them which system-wide technical decisions have been made, why, and which have not. `CLAUDE.md` states: "If there is no ADR, the decision has not been made."

## Options

### Option 1: Architecture Decision Records in the repository
- **Pros:** Versioned with the code; reviewed via PRs; one short file per decision; history preserved (superseded, never edited); readable by agents in any worktree.
- **Cons:** Requires discipline to keep them short and up to date.

### Option 2: A single living architecture document / wiki
- **Pros:** Everything in one place.
- **Cons:** Rationale and history get lost on edits; not available offline in worktrees (wiki); merge conflicts when several decisions change at once.

## Decision

Use ADRs in `architecture/adr/NNNN-short-title.md`, based on `architecture/adr/TEMPLATE.md`. Numbers are sequential and never reused. New ADRs start as `Proposed`; the orchestrator sets `Accepted` after product owner approval. An `Accepted` ADR is never edited in substance; a change is made by a new ADR that supersedes it (the old one gets status `Superseded by ADR-NNNN`, which is the only permitted edit). Only `Accepted` ADRs are binding for later phases.

## Consequences

- **Positive:** Clear, auditable decision trail; agents can check binding decisions without access to `docs/`.
- **Negative / accepted risks:** Some overhead per decision; readers may need to follow supersession chains.
- **Revisit when:** Never expected; the format can be adjusted by a superseding ADR.

## Open questions

- None.
