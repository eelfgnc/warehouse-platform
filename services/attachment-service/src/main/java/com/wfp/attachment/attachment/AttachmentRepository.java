package com.wfp.attachment.attachment;

import jakarta.persistence.LockModeType;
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
