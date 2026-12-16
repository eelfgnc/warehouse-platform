GitHub issue: #133

# feat(frontend): attachment upload and viewer, wired into inspection, packing and seller views

> Epic: [[EPIC-010]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AS · Area: `frontend`

## Goal
Reusable photo/PDF upload with preview and a viewer; add photos to inspection and packing and show packing photos to sellers.

## Related documents
- `architecture/use-cases/attachment/UC-ATTACHMENT-001.md` (UC-ATTACHMENT-001: Upload an attachment)
- `architecture/use-cases/attachment/UC-ATTACHMENT-002.md` (UC-ATTACHMENT-002: View attachment metadata and download its content)
- `architecture/use-cases/attachment/UC-ATTACHMENT-003.md` (UC-ATTACHMENT-003: Delete an unlinked attachment)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-002.md` (UC-FULFILLMENT-002: View own fulfillment orders (seller view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Upload component (multipart, `sellerId` for staff, size/type checks before upload, remove = delete unlinked), thumbnail/viewer (authenticated download), PDF download.
- Use it in the inspection screen (per line, max 10) and packing screen (max 10); show packing photos in the seller order detail (PO-2) and inspection photos in the seller shipment detail.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `413`/`415` show clear messages; removing a photo before submit deletes it.
- [ ] Seller views show uploader role only.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-008]]/03 (#126) — feat(attachment): metadata, download and delete
- [[EPIC-012]]/02 (#90) — feat(frontend): inspection screen with unit barcodes
- [[EPIC-012]]/07 (#118) — feat(frontend): packing and shipping screens

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-attachments-component` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
