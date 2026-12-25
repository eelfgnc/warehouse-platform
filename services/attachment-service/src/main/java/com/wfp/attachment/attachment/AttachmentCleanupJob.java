package com.wfp.attachment.attachment;

import com.wfp.attachment.common.audit.AuditEventPublisher;
import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.storage.ObjectStore;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * UC-ATTACHMENT-006: deletes uploads that no business record used and uploads that never completed, then removes the
 * objects of all deleted rows. Sent outbox rows, inbox rows and idempotency records are purged by the retention job.
 *
 * <p>Safe with several instances. Rows are claimed and changed by one statement with {@code SKIP LOCKED}: a row that
 * is being validated, linked or deleted is left to the next run, and one that changed just before is checked again.
 * A row is committed as {@code DELETED} before its object is removed, so a crash in between leaves an unused object,
 * never a visible attachment without its bytes; {@code object_deleted_at} stays empty until the next run removed it.
 * Nothing is remembered between runs, so whatever a run could not do (storage or database down) is done later.
 */
@Component
@Slf4j
@RequiredArgsConstructor
class AttachmentCleanupJob {

    private final JdbcClient jdbc;
    private final ObjectStore objects;
    private final AuditEventPublisher audit;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final CleanupProperties properties;

    @Scheduled(cron = "${attachment.cleanup.cron}")
    public void run() {
        // one failing step must not keep the others from running
        step("orphan clean-up", this::deleteOrphans);
        step("stale upload clean-up", this::failStaleUploads);
        step("object purge", this::purgeObjects);
    }

    private void step(String name, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("The {} failed and is retried in the next run", name, e);
        }
    }

    /** One transaction per batch: the deletions and their audit entries commit together. */
    private void deleteOrphans() {
        int total = 0;
        int batch;
        do {
            batch = transactions.execute(status -> deleteOrphanBatch());
            total += batch;
        } while (batch == properties.batchSize());
        log.info("Clean-up deleted {} unlinked attachments", total);
    }

    private int deleteOrphanBatch() {
        Instant now = clock.instant();
        List<Orphan> orphans = jdbc.sql("""
                        WITH orphan AS MATERIALIZED (
                            SELECT id FROM attachment
                            WHERE status = 'UPLOADED'
                              AND ((last_validated_at IS NULL AND created_at < :unvalidatedBefore)
                                OR (last_validated_at IS NOT NULL AND created_at < :validatedBefore))
                            ORDER BY created_at LIMIT :batch FOR UPDATE SKIP LOCKED
                        )
                        UPDATE attachment a
                        SET status = 'DELETED', deletion_reason = 'ORPHAN_CLEANUP', deleted_at = :now,
                            deleted_by = NULL, updated_at = :now, updated_by = NULL, version = a.version + 1
                        FROM orphan WHERE a.id = orphan.id
                        RETURNING a.id, a.seller_id, a.uploaded_by_role, a.last_validated_at IS NOT NULL AS validated
                        """)
                .param("unvalidatedBefore", Timestamp.from(now.minus(properties.unvalidatedAfter())))
                .param("validatedBefore", Timestamp.from(now.minus(properties.validatedAfter())))
                .param("batch", properties.batchSize())
                .param("now", Timestamp.from(now))
                .query((rs, i) -> new Orphan(rs.getObject("id", UUID.class), rs.getObject("seller_id", UUID.class),
                        rs.getString("uploaded_by_role"), rs.getBoolean("validated")))
                .list();
        for (Orphan orphan : orphans) {
            // TL-37: only the seller's own uploads are recorded with the seller-visible action.
            String action = Roles.SELLER.equals(orphan.uploadedByRole())
                    ? "ATTACHMENT_DELETED" : "STAFF_ATTACHMENT_DELETED";
            audit.recordAsSystem(action, "ATTACHMENT", orphan.id(), orphan.sellerId(),
                    Map.of("deletionReason", "ORPHAN_CLEANUP", "validated", orphan.validated()));
        }
        return orphans.size();
    }

    /** Not audited: the upload never completed (BR-4). */
    private void failStaleUploads() {
        int total = 0;
        int batch;
        do {
            Instant now = clock.instant();
            batch = jdbc.sql("""
                            WITH stale AS MATERIALIZED (
                                SELECT id FROM attachment
                                WHERE status = 'UPLOADING' AND created_at < :before
                                ORDER BY created_at LIMIT :batch FOR UPDATE SKIP LOCKED
                            )
                            UPDATE attachment a
                            SET status = 'DELETED', deletion_reason = 'UPLOAD_FAILED', deleted_at = :now,
                                deleted_by = NULL, updated_at = :now, updated_by = NULL, version = a.version + 1
                            FROM stale WHERE a.id = stale.id
                            """)
                    .param("before", Timestamp.from(now.minus(properties.staleUploadAfter())))
                    .param("batch", properties.batchSize())
                    .param("now", Timestamp.from(now))
                    .update();
            total += batch;
        } while (batch == properties.batchSize());
        log.info("Clean-up gave up {} uploads that never completed", total);
    }

    /**
     * No lock is held while storage is called: removing an object twice is harmless, and only the first confirmation
     * is written. The batches go by ID, so objects that cannot be removed do not hold back the others.
     */
    private void purgeObjects() {
        UUID after = new UUID(0, 0);
        List<DeletedObject> batch;
        int removed = 0;
        int failed = 0;
        String lastError = null;
        do {
            batch = jdbc.sql("""
                            SELECT id, object_key FROM attachment
                            WHERE status = 'DELETED' AND object_deleted_at IS NULL AND id > :after
                            ORDER BY id LIMIT :batch
                            """)
                    .param("after", after)
                    .param("batch", properties.batchSize())
                    .query((rs, i) -> new DeletedObject(rs.getObject("id", UUID.class), rs.getString("object_key")))
                    .list();
            for (DeletedObject object : batch) {
                after = object.id();
                try {
                    objects.delete(object.key());
                    confirmRemoval(object.id());
                    removed++;
                } catch (RuntimeException e) {
                    failed++;
                    lastError = e.toString();
                }
            }
        } while (batch.size() == properties.batchSize());
        log.info("Clean-up removed {} objects", removed);
        if (failed > 0) {
            log.warn("{} objects could not be removed and are retried in the next run, last error: {}", failed,
                    lastError);
        }
    }

    private void confirmRemoval(UUID id) {
        jdbc.sql("""
                        UPDATE attachment SET object_deleted_at = :now, updated_at = :now, version = version + 1
                        WHERE id = :id AND object_deleted_at IS NULL
                        """)
                .param("now", Timestamp.from(clock.instant()))
                .param("id", id)
                .update();
    }

    private record Orphan(UUID id, UUID sellerId, String uploadedByRole, boolean validated) {
    }

    private record DeletedObject(UUID id, String key) {
    }
}
