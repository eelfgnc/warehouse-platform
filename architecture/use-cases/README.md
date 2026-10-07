# Use Cases

The central reference for user and system behaviour. Development agents read business rules **from here** (`docs/` is not in git).

## Conventions

- Use case codes follow `UC-<MODULE>-NNN`; `<MODULE>` is upper-case and stable, the number is three digits within the module.
- File path: `architecture/use-cases/<module-folder>/UC-<MODULE>-NNN.md`.
- New use cases take the next number after the current highest; deleted codes are never reused.
- Every use case follows the [template](TEMPLATE.md). Flows are drawn with Mermaid.
- Undecided expectations are marked under **Open decisions**.

## Module index

| Module | Code | Status | Use cases |
|---|---|---|---|
| — | — | — | No use cases yet (written by `planner` in phase 4). |

## Status definitions

- **Draft:** Use cases written, awaiting product owner approval.
- **Approved:** Approved by the product owner; issues may be created from them.
- **Implemented:** All acceptance criteria are met by merged code.
