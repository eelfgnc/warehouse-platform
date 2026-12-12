# Read my notifications and mark them as read

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-007` |
| Service(s) | `activity-service`, `frontend` (notification bell, unread badge, notification list) |
| Actors | Seller, Warehouse Worker, Warehouse Manager, Admin, Applicant (authenticated user without a role) |
| Goal | Every user sees the notifications addressed to them, the number of unread ones, and can mark one or all as read. |

## Preconditions

- The caller is authenticated (any role, or no role at all; TL-10).

## Trigger

- `GET /api/v1/notifications` (filter `read`, plus `page`, `size`).
- `GET /api/v1/notifications/unread-count`.
- `POST /api/v1/notifications/{notificationId}/mark-read`.
- `POST /api/v1/notifications/mark-all-read`.

## Main flow

1. The service computes the caller's **audience keys** from the token only:
   - `U:<sub>`;
   - `S:<seller_id>` (only with role `SELLER`);
   - `R:<role>` for each role in `roles`;
   - `WR:<warehouseId>:<role>` for each warehouse in `warehouse_ids` and each staff role.
2. **List:** notifications with `audience_key = ANY(<keys>)`, joined with the caller's read marks, sorted by `createdAt` descending (ties by ID). Each item: `id`, `type`, `title`, `body`, `linkResourceType`, `linkResourceId`, `occurredAt`, `createdAt`, `read`, `readAt`. Filter `read=true|false`.
3. **Unread count:** `{ "unreadCount": <n> }` for the same audience without a read mark of the caller.
4. **Mark read:** the service loads the notification and checks that its audience key is one of the caller's keys; it inserts the read mark `(sub, notificationId, now)` with `ON CONFLICT DO NOTHING` and returns `200` with the notification (`read = true`).
5. **Mark all read:** the service inserts read marks for all notifications currently matching the caller's keys (`ON CONFLICT DO NOTHING`) and returns `200` with `{ "unreadCount": <n> }` computed after the insert (TL-20).

```mermaid
sequenceDiagram
    actor U as User
    participant G as Gateway
    participant A as activity-service
    U->>G: GET /api/v1/notifications/unread-count
    G->>A: forward (JWT)
    A->>A: keys from token (U:, S:, R:, WR:)
    A-->>U: 200 {unreadCount}
    U->>G: GET /api/v1/notifications?read=false
    A-->>U: 200 page
    U->>G: POST /api/v1/notifications/{id}/mark-read
    A->>A: audience matches? insert read mark
    A-->>U: 200 notification (read = true)
```

## Alternative flows

- **A1 — Mark read twice:** idempotent; `200` with the same `readAt`.
- **A2 — Seller notifications and several users of one seller:** read state is per user; a notification marked read by one user stays unread for others.
- **A3 — Notification created after mark-all-read started:** stays unread.
- **A4 — New Admin or manager:** sees up to 90 days of earlier role-addressed notifications as unread.

## Error flows

- **E1 — `mark-read` on a notification not addressed to the caller, purged, or unknown:** `404` `RESOURCE_NOT_FOUND`.
- **E2 — Invalid `read` value, `size` > 100, invalid UUID:** `400` `VALIDATION_FAILED`.
- **E3 — Missing/invalid token:** `401` `UNAUTHENTICATED`.

## Business rules

- **BR-1:** Recipients are resolved only from the token (`sub`, `seller_id`, `roles`, `warehouse_ids`); no request parameter can widen them.
- **BR-2:** `ADMIN` is **not** unrestricted for notifications: an Admin sees only notifications addressed to them, to role `ADMIN`, or (with a staff role and claim) to their warehouses.
- **BR-3:** Read state is per user; there is no "mark unread" in v1.
- **BR-4:** A membership change becomes effective for warehouse-role notifications when the token is refreshed (at most 5 minutes).
- **BR-5:** Notifications older than 90 days are no longer listed (purged, UC-ACTIVITY-008).
- **BR-6:** Pagination: default size 20, max 100; sort fixed to `createdAt` descending.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `read` | `true` or `false` | `400` `VALIDATION_FAILED` |
| `page`, `size` | api-conventions section 6 | `400` `VALIDATION_FAILED` |
| `notificationId` | UUID | `400` `VALIDATION_FAILED` |

## Data created or changed

- `notification_read`: insert only (mark read / mark all read).

## Events published / consumed

- None.

## Authorization

- Any authenticated user, including role-less applicants whose keys then only contain `U:<sub>` (TL-10); access is limited to notifications matching the caller's audience keys.

## Audit and traceability

- Not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-10 (any authenticated user, including role-less applicants).
- Resolved: see phase-4-decisions.md TL-20 (`mark-all-read` returns `200 {unreadCount}`).

## Acceptance criteria

- [ ] A seller sees seller-addressed notifications of their own seller and user-addressed ones for their `sub`, but not those of another seller.
- [ ] A manager with `warehouse_ids = [A]` sees `TASK_WITHOUT_WORKER` of warehouse A but not of B.
- [ ] An Admin sees `SELLER_APPLICATION_SUBMITTED` but not seller notifications.
- [ ] `unread-count` decreases by one after `mark-read`, and marking the same notification again returns `200` without change.
- [ ] `mark-read` on a notification of another audience returns `404`.
- [ ] A role-less (rejected) applicant can list and mark read their `SELLER_APPLICATION_REJECTED` notification.
- [ ] `mark-all-read` returns `200` with `{ "unreadCount": 0 }` (unless newer notifications arrived) and makes `unread-count` return 0 for the caller while another user of the same audience still has the notifications unread.
- [ ] `read=false` returns only notifications without a read mark of the caller.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Missing/invalid credentials get 401.
