# Epic and Task Sources

Source texts for GitHub issues. Because issue numbers can change, cross-file references use the identifiers below.

## Naming

- Epic: `epic-NNN.md` (three digits, zero-padded; e.g. `epic-003.md`)
- Sub-tasks: `epic-NNN/NN-short-title.md` (e.g. `epic-003/02-product-crud-api.md`)

## Reference format

- Epic: `[[EPIC-003]]`
- Sub-task: `[[EPIC-003]]/02`

Each file starts with a link to its GitHub issue (added once the issue is created).

## Sub-task file contents

1. **Goal:** one sentence
2. **Related documents:** links to UC, service and DB documents
3. **Scope** / **Out of scope**
4. **Acceptance criteria:** testable items
5. **Dependencies:** `[[EPIC-NNN]]/NN` references
6. **Area:** `backend:<service>` or `frontend`
