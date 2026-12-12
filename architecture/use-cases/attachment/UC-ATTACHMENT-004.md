# Validate attachment references for another service

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-004` |
| Service(s) | `attachment-service` (internal API); callers: `inbound-service` (inspection photos), `fulfillment-service` (packing photos), `inventory-service` (damage photos) |
| Actors | System (calling service, with the user's forwarded token) |
| Goal | Before a business record stores attachment IDs, the caller learns which IDs exist, are not deleted and belong to the same seller as the record. |

## Preconditions

- The calling service is processing a user request (inspection, pack, `DAMAGED` adjustment) and forwards the user's token.
- The endpoint is reachable only inside the platform (the gateway never routes `/internal/**`).

## Trigger

`POST /internal/v1/attachment-validations` with body `{ "sellerId": "<uuid>", "attachmentIds": ["<uuid>", ...] }`.

## Main flow

1. The calling service sends the seller of the business record and the attachment IDs from the user's request.
2. attachment-service reads all IDs (`id = ANY(:ids)`).
3. An ID is **valid** if the attachment exists, `seller_id = sellerId`, and status is `UPLOADED` or `LINKED`.
4. In one transaction, `last_validated_at = now` is set for every valid ID.
5. The service returns `200` with one result per requested ID: `attachmentId`, `valid` (boolean).
6. The caller rejects its own request with its own domain error (e.g. `INVALID_ATTACHMENT`) if any ID is invalid.

```mermaid
sequenceDiagram
    participant C as Calling service (inbound / fulfillment / inventory)
    participant A as attachment-service
    C->>A: POST /internal/v1/attachment-validations {sellerId, attachmentIds} (user token)
    A->>A: read ids, check seller + status
    A->>A: tx: last_validated_at = now for valid ids
    A-->>C: 200 [{attachmentId, valid}]
```

## Alternative flows

- **A1 — Some IDs invalid:** the response still is `200`; invalid IDs have `valid = false`. Only valid IDs get `last_validated_at`.

## Error flows

- **E1 — Missing `sellerId`, empty or missing `attachmentIds`, more than 100 IDs, invalid UUIDs:** `422` `VALIDATION_FAILED`.
- **E2 — Malformed JSON:** `400` `MALFORMED_REQUEST`.
- **E3 — Missing/invalid token:** `401`. Token without a staff role (e.g. `SELLER`, or a `SERVICE` client token): `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Foreign attachments (other seller) and unknown or deleted attachments are all reported only as `valid = false`; the response never reveals which case applies or who owns the attachment.
- **BR-2:** A successful validation records `last_validated_at`. This switches the orphan cleanup from 24 hours to 7 days (UC-ATTACHMENT-006), which covers a slow event path between validation and linking.
- **BR-3:** Validation does not link the attachment; linking happens only through domain events (UC-ATTACHMENT-005).
- **BR-4:** Duplicate IDs in the request are answered once per distinct ID.
- **BR-5:** The endpoint performs no outgoing calls (keeps the "one synchronous call per request" rule for callers).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `sellerId` | Required UUID | `422` `VALIDATION_FAILED` |
| `attachmentIds` | Required, 1–100 UUIDs (TL-12) | `422` `VALIDATION_FAILED` |

## Data created or changed

- `attachment.last_validated_at` (and `updated_at`) for valid IDs. No audit.

## Events published / consumed

- None.

## Authorization

- Internal endpoint; accepts only a forwarded user token with a staff role (`WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`). `SELLER` tokens are never forwarded by the three callers and are rejected; `SERVICE` client tokens are not accepted because every call is part of a user request (TL-4).

## Audit and traceability

- Not audited. The forwarded `traceparent` links the call to the user request.

## Open decisions

- Resolved: see phase-4-decisions.md TL-4 (forwarded staff token, as stated here) and TL-12 (max 100 IDs per internal batch call).

## Acceptance criteria

- [ ] For an own `UPLOADED` attachment the result is `valid = true` and `last_validated_at` is set.
- [ ] For an attachment of another seller, a deleted attachment and an unknown ID the result is `valid = false`, and the three cases are indistinguishable in the response.
- [ ] A `LINKED` attachment of the same seller is valid (attachments are reusable across workflows).
- [ ] The response has one entry per distinct requested ID.
- [ ] A request with 101 IDs returns `422 VALIDATION_FAILED`; a forwarded `SELLER` token returns `403`.
- [ ] The endpoint is not reachable through the gateway.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
