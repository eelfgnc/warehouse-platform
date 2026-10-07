# `<Use Case Name>`

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-<MODULE>-NNN` |
| Service(s) | `<service name / frontend>` |
| Actors | `<Seller, Warehouse Worker, Warehouse Manager, Admin, system, external service>` |
| Goal | `<expected outcome>` |

## Preconditions

- `<identity, role, data and system conditions>`

## Trigger

`<user action, system event, or scheduled job>`

## Main flow

1. `<step>`
2. `<step>`

```mermaid
sequenceDiagram
    actor U as User
    participant G as Gateway
    participant S as Service
    U->>G: Request
    G->>S: Request
    S-->>U: Result
```

## Alternative flows

- **A1 — `<name>`:** `<valid behaviour that diverges from the main flow>`

## Error flows

- **E1 — `<name>`:** `<HTTP status, error code and system behaviour>`

## Business rules

- **BR-1:** `<rule>`

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `<field>` | `<constraint>` | `<HTTP status and error code>` |

## Data created or changed

- `<table/record; create, update, delete/archive behaviour>`

## Events published / consumed

- `<EventName — when it is published, who consumes it; otherwise "None.">`

## Authorization

- `<which role can do what; a seller can only access their own data, etc.>`

## Audit and traceability

- `<audit log entry, correlation ID, metrics>`

## Open decisions

- `<anything not yet decided; otherwise "None.">`

## Acceptance criteria

- [ ] `<testable criterion>`
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
