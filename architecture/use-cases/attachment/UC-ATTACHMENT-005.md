# Link attachments referenced by business events

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-005` |
| Service(s) | `attachment-service` (consumer) |
| Actors | System (events of inbound-service, fulfillment-service, inventory-service) |
| Goal | Attachments that a committed business record references are marked linked, so they are kept and can no longer be deleted or cleaned up. |

## Preconditions

- attachment-service consumes `inbound.inbound-shipment.events`, `fulfillment.fulfillment-order.events` and `inventory.quarantine-lot.events`.

## Trigger

| Event | Resource type / ID | Attachment IDs | Link time |
|---|---|---|---|
| `inbound.InboundShipmentInspected.v1` | `INBOUND_SHIPMENT` / `shipmentId` | Union of `lines[].attachmentIds[]` | `inspectedAt` |
| `fulfillment.FulfillmentOrderPacked.v1` | `FULFILLMENT_ORDER` / `orderId` | `attachmentIds[]` | `packedAt` |
| `inventory.QuarantineLotCreated.v1` | `QUARANTINE_LOT` / `lotId` | `attachmentIds[]` | `createdAt` |

All other event types on these topics are ignored without an inbox row.

## Main flow

1. In one transaction the consumer inserts the event ID into `processed_event`; a duplicate is skipped.
2. It locks the referenced attachment rows (`id = ANY(:ids) FOR UPDATE`).
3. For each attachment with status `UPLOADED` or `LINKED` whose `seller_id` equals the event's `sellerId`:
   - insert an `attachment_reference` (`attachment_id`, `seller_id`, `resource_type`, `resource_id`, `source_event_id`, `source_event_type`, `linked_at`), `ON CONFLICT DO NOTHING`;
   - if it was `UPLOADED`: set `status = LINKED`, `linked_at`, `updated_by = NULL`.
4. Commit.

```mermaid
sequenceDiagram
    participant P as Producer (inbound / fulfillment / inventory)
    participant K as Kafka
    participant A as attachment-service
    P--)K: Inspected / Packed / QuarantineLotCreated (attachmentIds)
    K--)A: event
    A->>A: tx: inbox, lock rows
    loop each attachment id
        alt UPLOADED/LINKED and same seller
            A->>A: insert attachment_reference; UPLOADED -> LINKED
        else unknown / DELETED / UPLOADING / other seller
            A->>A: no change, warn + metric
        end
    end
```

## Alternative flows

- **A1 — Attachment already linked by another workflow** (e.g. an inspection photo referenced again by the quarantine lot created from it): only an additional `attachment_reference` row is written; status stays `LINKED`.
- **A2 — Empty attachment list:** only the `processed_event` row is written.
- **A3 — Duplicate event (also after inbox purge):** the unique `(attachment_id, resource_type, resource_id)` prevents duplicate references.

## Error flows

- **E1 — ID unknown, `DELETED`, `UPLOADING`, or seller mismatch:** no change for that ID; a warning is logged and metric `attachment_link_rejected_total{reason}` incremented. The event is **not** sent to the DLT: this is a documented late/superseded case (the attachment may have been deleted or cleaned up after validation), acknowledged and ignored per TL-9. The remaining IDs are processed normally.
- **E2 — Malformed event** (unparseable, or `sellerId` missing): non-retryable, straight to the DLT `<topic>.dlt`, logged at `ERROR` (TL-9).
- **E3 — Database unavailable:** transient; retried 3 times, then DLT (TL-9).

## Business rules

- **BR-1:** Linking happens only through domain events of committed business records, never through the validation call.
- **BR-2:** All references are kept; the "first reference" shown in metadata is the one with the smallest `linked_at` (ties by ID).
- **BR-3:** `LINKED` is terminal in v1; linked attachments are never deleted or cleaned up.
- **BR-4:** References are stored only when the attachment's seller equals the event's seller.
- **BR-5:** Linking is a system action; it is not audited.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event `sellerId` | Present | No retry; DLT + `ERROR` log (TL-9) |
| Per attachment | Exists, readable, same seller | Skipped with warning and metric |

## Data created or changed

- `attachment`: `status`, `linked_at`, `updated_at`, `updated_by = NULL`, `version`.
- `attachment_reference`: new rows.
- `processed_event`: new row.

## Events published / consumed

- Consumed: `inbound.InboundShipmentInspected.v1`, `fulfillment.FulfillmentOrderPacked.v1`, `inventory.QuarantineLotCreated.v1`.
- Published: none.

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- No audit event. Rejected links are visible in logs (with event ID, never personal data) and the metric `attachment_link_rejected_total`.

## Open decisions

- None.

## Acceptance criteria

- [ ] A `FulfillmentOrderPacked` with two valid IDs sets both to `LINKED` with `linkedAt = packedAt` and creates two `FULFILLMENT_ORDER` references.
- [ ] An `InboundShipmentInspected` with IDs spread over several lines links the union of all IDs.
- [ ] A `QuarantineLotCreated` referencing an already linked inspection photo adds a `QUARANTINE_LOT` reference; the first reference shown in metadata stays the shipment.
- [ ] An ID of another seller is not linked, the metric increases, and the event is not dead-lettered.
- [ ] Delivering the same event twice creates no duplicate references.
- [ ] After linking, `DELETE` returns `409 ATTACHMENT_LINKED` and the cleanup job never deletes the attachment.
