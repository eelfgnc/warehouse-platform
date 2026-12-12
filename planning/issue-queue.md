# Issue Queue

The **single source of truth** for the order of open implementation issues. Maintained by the orchestrator and `planner`; development agents never edit this file.

## Prioritization principles

1. Incorrect behaviour, data security and inventory consistency problems come first.
2. Infrastructure and contract work that unblocks several other issues (scaffolding, gateway, shared library, API contracts) comes before the issues that depend on it.
3. Well-scoped, narrow issues come before those waiting for a product decision.
4. Dependency order within the same flow is preserved (e.g. Receiving → Inspection → Put Away).
5. Epics are not queued as implementation work; their sub-tasks are.

## Queue

**Status:** `ready` · `in-progress` · `in-review` (PR open) · `blocked` (with a note) · `done`
**Parallel group:** Issues with the same letter, whose dependencies are closed and which touch **different services/folders**, can be handed to different agents at the same time.

| Order | Issue | Sprint | Area | Parallel group | Status | Dependency / note |
| ----: | ----: | ------ | ---- | :------------: | ------ | ----------------- |
| — | — | — | — | — | — | No issues yet (filled in by `planner` in phase 5). |

## Automation protocol

On every development round the orchestrator:

1. Verifies on GitHub that the issues are still open and their dependencies are closed.
2. Picks the `ready` row with the lowest order number. It may also pick other `ready` rows from the same parallel group (provided they touch a different service/folder); `blocked` rows are skipped.
3. Hands each issue to the matching development agent (`backend-dev` / `frontend-dev`) in its own worktree and sets the row to `in-progress`.
4. The agent runs the tests; if they fail or a product decision is unclear, no PR is opened, the row becomes `blocked` and the blocker is noted.
5. On success the agent opens a draft PR; the row becomes `in-review`. `reviewer` and `qa` review the PR.
6. **Review loop:** if the review or QA has blocking (🔴) or not-met (❌) findings, the orchestrator starts the same development agent in review-response mode with the PR number and fix round `n` (starting at 1), then runs `reviewer` (and `qa` if code changed) again. After round 3, if blocking findings remain, the row becomes `blocked` and the open points are escalated to the product owner.
7. When the product owner merges the PR, the row becomes `done` with the PR number in the note; issues it unblocks become `ready`.
8. If an issue is already satisfied, the evidence is posted as an issue comment and no unnecessary code change is made.
