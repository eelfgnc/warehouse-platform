package com.wfp.attachment.attachment;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    /** Locks the row, so a concurrent delete or linking waits and then sees the committed status. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attachment a where a.id = :id")
    Optional<Attachment> findForUpdate(UUID id);

    /** Locks the rows in ID order (as the validation does), so overlapping events cannot deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attachment a where a.id in :ids order by a.id")
    List<Attachment> findAllForUpdate(Collection<UUID> ids);

    /**
     * Records the validation of those IDs that are visible and of this seller, and returns exactly them. Check and
     * write are one statement: a row that a concurrent delete holds is waited for and checked again, so it is not
     * reported once the delete committed. The rows are locked in ID order, so overlapping calls cannot deadlock.
     */
    @Query(nativeQuery = true, value = """
            WITH valid AS (
                SELECT id FROM attachment
                WHERE id IN (:ids) AND seller_id = :sellerId AND status IN ('UPLOADED', 'LINKED')
                ORDER BY id FOR NO KEY UPDATE
            )
            UPDATE attachment a
            SET last_validated_at = :now, updated_at = :now, updated_by = :userId, version = a.version + 1
            FROM valid WHERE a.id = valid.id
            RETURNING a.id
            """)
    List<UUID> recordValidation(UUID sellerId, Collection<UUID> ids, Instant now, UUID userId);

    /** The first business record that referenced the attachment (smallest {@code linked_at}, ties by ID). */
    @Query(nativeQuery = true, value = """
            SELECT resource_type AS "resourceType", resource_id AS "resourceId"
            FROM attachment_reference WHERE attachment_id = :attachmentId
            ORDER BY linked_at, id LIMIT 1
            """)
    Optional<FirstReference> findFirstReference(UUID attachmentId);

    interface FirstReference {

        String getResourceType();

        UUID getResourceId();
    }
}
