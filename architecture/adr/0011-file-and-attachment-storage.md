# ADR 0011: File and attachment storage: S3 API, pinned MinIO image locally, files referenced by attachment ID

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Photos and documents are attached at several workflow stages, e.g. inspection damage photos; the business documents say "attachments are reusable across workflows". Binary files do not belong in PostgreSQL. The business design suggests **MinIO**, and the product owner prefers it as a widely used, familiar tool.

State of MinIO (verified October 2026): the community edition stopped publishing binaries and images in October 2025, went into maintenance mode and its repository was archived in 2026. On **2026-09-11 the `minio/minio` and `minio/mc` repositories were deleted from Docker Hub**. Frozen legacy builds remain on Docker Hub as `bitnamilegacy/minio`; tag `2025.7.23-debian-12-r5` was verified to exist on 2026-10-07. The last community release `RELEASE.2025-09-07T16-13-09Z` is reportedly still served from `quay.io/minio/minio`, but this could not be verified (the registry API requires authentication).

## Options

Storage backend (all used through the **S3 API**, so the backend is replaceable):

### Option 1: MinIO, last community release pinned (chosen)
- **Pros:** Familiar to the product owner; most tutorials and tools use it; single light container; mature S3 compatibility; web console for browsing objects.
- **Cons:** Frozen image with no security patches ever again; the registry may disappear without notice (as Docker Hub did); console admin features were already removed in 2025.

### Option 2: SeaweedFS (`chrislusf/seaweedfs`, single container with S3 gateway)
- **Pros:** Apache 2.0, actively maintained, light, broad S3 compatibility.
- **Cons:** Unfamiliar; configuration differs from MinIO.

### Option 3: Garage
- **Pros:** Very small single binary, designed for self-hosting.
- **Cons:** AGPL licence; needs a cluster layout step even for one node; partial S3 feature set.

### Option 4: Local filesystem volume / database `bytea`
- **Pros:** Nothing extra.
- **Cons:** Does not teach object storage; bloats the database or does not scale beyond one instance.

LocalStack is not considered: since March 2026 it requires an account token.

How services reference files:
- **A. Attachment ID + metadata owned by one place, bytes in object storage (chosen):** other services store only an opaque `attachmentId`.
- **B. Every service stores raw object keys/URLs:** URLs leak storage details, break when storage changes and make reuse across workflows hard.

## Decision

- **Local backend: MinIO**, image pinned to `bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:f24044f19432b7664fb956eade7dbb55ed5f7f22f08eb7c8fce68ac0ffaceca4` (amd64 digest, verified on Docker Hub 2026-10-07). Alternative: `quay.io/minio/minio:RELEASE.2025-09-07T16-13-09Z` (unverified); documented replacement: **SeaweedFS** (Option 2).
- Services use **only the S3 API** via AWS SDK for Java v2 (path-style access, endpoint and credentials from configuration). No MinIO-specific SDK, admin API or `mc` client is used by services; buckets are created at startup through the S3 API (or an init step in `infra/`). Tests use a container of the same pinned image, set explicitly (Testcontainers' default `minio/minio` image no longer exists).
- Attachment **metadata** (ID, owning seller, file name, content type, size, checksum, uploader, created at) is owned by exactly one service; phase 2 decides whether this is a dedicated attachment capability or part of an existing service. Other services keep only `attachmentId`s.
- Object keys are generated (`<sellerId>/<attachmentId>`), never derived from user file names. One bucket per environment.
- v1: upload and download are **proxied through the owning service** via the gateway, so authorization and tenancy (ADR-0008) are enforced uniformly and storage is not exposed to the browser. Allowed types: **photos (JPEG, PNG, WebP) and PDF only**; max **10 MB** per file.
- **Videos** are out of scope in v1; they will be added later with presigned URLs for direct browser upload/download.

## Consequences

- **Positive:** Familiar tool; replaceable backend; consistent authorization; reusable attachments.
- **Negative / accepted risks:**
  - The MinIO image is **frozen and gets no security patches**. Accepted because it runs only on the local developer machine and in CI, never exposed to the internet and never with real data.
  - The image may become unpullable at any time (MinIO already deleted its Docker Hub repositories). Because services talk only to the S3 API, switching to SeaweedFS (or the Bitnami legacy image) is a **change in `infra/` Compose files and test image names only**, not in service code.
  - Proxying puts file bytes through the JVMs (acceptable at 10 MB).
- **Revisit when:** **before any non-local deployment** (choose a maintained store: managed S3 or a maintained self-hosted product); when the pinned image can no longer be pulled; or when videos/large files are required.

## Open questions

- None. (Product owner decided: MinIO pinned locally with SeaweedFS as fallback; photos and PDF only in v1, videos later with presigned URLs.)
