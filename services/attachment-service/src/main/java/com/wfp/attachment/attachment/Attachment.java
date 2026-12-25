package com.wfp.attachment.attachment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Metadata of one stored file (data model 3.1). Created in {@code UPLOADING}, before the bytes are written. */
@Entity
@Table(name = "attachment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Attachment {

    @Id
    private UUID id;
    private UUID sellerId;
    private String objectKey;
    private String fileName;
    private String contentType;
    private long sizeBytes;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "checksum_sha256", length = 64)
    private String checksumSha256;
    @Enumerated(EnumType.STRING)
    private AttachmentStatus status;
    private Instant storedAt;
    private Instant lastValidatedAt;
    private Instant linkedAt;
    private Instant deletedAt;
    private UUID deletedBy;
    private String deletionReason;
    private Instant objectDeletedAt;
    private String uploadedByRole;
    private Instant createdAt;
    private UUID createdBy;
    private Instant updatedAt;
    private UUID updatedBy;
    @Version
    private Long version;

    Attachment(UUID id, UUID sellerId, String fileName, String contentType, long sizeBytes, String checksumSha256,
               String uploadedByRole, UUID uploaderId, Instant now) {
        this.id = id;
        this.sellerId = sellerId;
        this.objectKey = sellerId + "/" + id;
        this.fileName = fileName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.checksumSha256 = checksumSha256;
        this.status = AttachmentStatus.UPLOADING;
        this.uploadedByRole = uploadedByRole;
        this.createdAt = now;
        this.createdBy = uploaderId;
        this.updatedAt = now;
        this.updatedBy = uploaderId;
    }

    void markStored(Instant now) {
        requireUploading();
        status = AttachmentStatus.UPLOADED;
        storedAt = now;
        updatedAt = now;
        updatedBy = createdBy;
    }

    /** The bytes could not be written. The object is left to the purge of deleted rows ({@code objectDeletedAt}). */
    void markUploadFailed(Instant now) {
        requireUploading();
        status = AttachmentStatus.DELETED;
        deletionReason = "UPLOAD_FAILED";
        deletedAt = now;
        deletedBy = createdBy;
        updatedAt = now;
        updatedBy = null;
    }

    boolean isVisible() {
        return status == AttachmentStatus.UPLOADED || status == AttachmentStatus.LINKED;
    }

    /** UC-ATTACHMENT-005: a committed business record references it. {@code LINKED} is terminal (BR-3). */
    void markLinked(Instant eventTime, Instant now) {
        if (status != AttachmentStatus.UPLOADED) {
            throw new IllegalStateException("Attachment " + id + " is " + status + ", not UPLOADED");
        }
        status = AttachmentStatus.LINKED;
        linkedAt = eventTime;
        updatedAt = now;
        updatedBy = null;
    }

    /** UC-ATTACHMENT-003: only an unlinked attachment. The bytes are removed afterwards. */
    void markDeletedByUser(UUID userId, Instant now) {
        if (status != AttachmentStatus.UPLOADED) {
            throw new IllegalStateException("Attachment " + id + " is " + status + ", not UPLOADED");
        }
        status = AttachmentStatus.DELETED;
        deletionReason = "USER_REQUEST";
        deletedAt = now;
        deletedBy = userId;
        updatedAt = now;
        updatedBy = userId;
    }

    /** The object of a deleted attachment is confirmed gone (data model 5.4). */
    void markObjectDeleted(Instant now) {
        if (status != AttachmentStatus.DELETED) {
            throw new IllegalStateException("Attachment " + id + " is " + status + ", not DELETED");
        }
        objectDeletedAt = now;
        updatedAt = now;
    }

    private void requireUploading() {
        if (status != AttachmentStatus.UPLOADING) {
            throw new IllegalStateException("Attachment " + id + " is " + status + ", not UPLOADING");
        }
    }
}
