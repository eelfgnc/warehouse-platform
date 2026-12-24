-- Attachment metadata (architecture/database/attachment-service.md 3.1). The bytes live in object storage.
-- attachment_reference comes with the linking of attachments to business records.
CREATE TABLE attachment (
    id                uuid         NOT NULL,
    seller_id         uuid         NOT NULL,
    object_key        varchar(100) NOT NULL,
    file_name         varchar(255) NOT NULL,
    content_type      varchar(50)  NOT NULL,
    size_bytes        bigint       NOT NULL,
    checksum_sha256   char(64)     NOT NULL,
    status            varchar(20)  NOT NULL DEFAULT 'UPLOADING',
    stored_at         timestamptz,
    last_validated_at timestamptz,
    linked_at         timestamptz,
    deleted_at        timestamptz,
    deleted_by        uuid,
    deletion_reason   varchar(20),
    object_deleted_at timestamptz,
    uploaded_by_role  varchar(30)  NOT NULL,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    created_by        uuid         NOT NULL,
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    updated_by        uuid,
    version           bigint       NOT NULL DEFAULT 0,
    CONSTRAINT pk_attachment PRIMARY KEY (id),
    CONSTRAINT uq_attachment_object_key UNIQUE (object_key),
    CONSTRAINT ck_attachment_object_key CHECK (object_key = seller_id::text || '/' || id::text),
    CONSTRAINT ck_attachment_status CHECK (status IN ('UPLOADING', 'UPLOADED', 'LINKED', 'DELETED')),
    CONSTRAINT ck_attachment_content_type
        CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp', 'application/pdf')),
    CONSTRAINT ck_attachment_size CHECK (size_bytes BETWEEN 1 AND 10485760),
    CONSTRAINT ck_attachment_checksum CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_attachment_file_name CHECK (length(file_name) BETWEEN 1 AND 255),
    CONSTRAINT ck_attachment_uploader_role
        CHECK (uploaded_by_role IN ('SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')),
    CONSTRAINT ck_attachment_deletion_reason
        CHECK (deletion_reason IS NULL OR deletion_reason IN ('USER_REQUEST', 'ORPHAN_CLEANUP', 'UPLOAD_FAILED')),
    CONSTRAINT ck_attachment_stored CHECK (status NOT IN ('UPLOADED', 'LINKED') OR stored_at IS NOT NULL),
    CONSTRAINT ck_attachment_linked CHECK (status = 'DELETED' OR (status = 'LINKED') = (linked_at IS NOT NULL)),
    CONSTRAINT ck_attachment_deleted
        CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL AND deletion_reason IS NOT NULL)),
    CONSTRAINT ck_attachment_deleted_by
        CHECK (deletion_reason IS DISTINCT FROM 'USER_REQUEST' OR deleted_by IS NOT NULL),
    CONSTRAINT ck_attachment_object_deleted CHECK (object_deleted_at IS NULL OR status = 'DELETED'),
    CONSTRAINT ck_attachment_version CHECK (version >= 0)
);
CREATE INDEX ix_attachment_orphan_candidates ON attachment (created_at) WHERE status = 'UPLOADED';
CREATE INDEX ix_attachment_stale_uploading ON attachment (created_at) WHERE status = 'UPLOADING';
CREATE INDEX ix_attachment_object_purge ON attachment (deleted_at)
    WHERE status = 'DELETED' AND object_deleted_at IS NULL;
