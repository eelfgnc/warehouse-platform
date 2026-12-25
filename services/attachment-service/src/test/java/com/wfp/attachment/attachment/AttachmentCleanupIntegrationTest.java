package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.audit.AuditEventPublisher;
import com.wfp.attachment.storage.ObjectStore;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;

/** UC-ATTACHMENT-006, with a fixed clock. */
class AttachmentCleanupIntegrationTest extends AttachmentApiTestBase {

    private static final Instant NOW = Instant.parse("2031-06-01T12:00:00Z");

    @Autowired ObjectStore objects;
    @Autowired AuditEventPublisher audit;
    @Autowired TransactionTemplate transactions;

    private AttachmentCleanupJob job(int batchSize) {
        return new AttachmentCleanupJob(jdbc, objects, audit, transactions, Clock.fixed(NOW, ZoneOffset.UTC),
                new CleanupProperties(Duration.ofHours(24), Duration.ofDays(7), Duration.ofHours(1), batchSize));
    }

    private void run() {
        job(100).run();
    }

    private UUID aged(UUID id, Duration age) {
        jdbc.sql("UPDATE attachment SET created_at = ? WHERE id = ?")
                .params(Timestamp.from(NOW.minus(age)), id).update();
        return id;
    }

    private UUID validated(UUID id) {
        jdbc.sql("UPDATE attachment SET last_validated_at = ? WHERE id = ?")
                .params(Timestamp.from(NOW.minus(Duration.ofMinutes(1))), id).update();
        return id;
    }

    @Test
    void uc006_neverValidatedIsDeletedAfter24HoursWithASystemAudit() throws Exception {
        UUID old = aged(sellerUpload(), Duration.ofHours(25));
        UUID recent = aged(sellerUpload(), Duration.ofHours(23));

        run();

        assertThat(row(old)).containsEntry("status", "DELETED").containsEntry("deletion_reason", "ORPHAN_CLEANUP")
                .containsEntry("deleted_at", Timestamp.from(NOW)).containsEntry("deleted_by", null)
                .containsEntry("updated_by", null).containsEntry("object_deleted_at", Timestamp.from(NOW));
        assertThat(objectExists(old)).isFalse();
        assertThat(audits(old, "_DELETED")).singleElement().satisfies(data -> {
            assertThat(data.path("action").asString()).isEqualTo("ATTACHMENT_DELETED");
            assertThat(data.path("actorId").asString()).isEqualTo("system:attachment-service");
            assertThat(data.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
            assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
            assertThat(data.path("resourceType").asString()).isEqualTo("ATTACHMENT");
            assertThat(data.path("details").path("deletionReason").asString()).isEqualTo("ORPHAN_CLEANUP");
            assertThat(data.path("details").path("validated").asBoolean()).isFalse();
        });
        assertThat(row(recent)).containsEntry("status", "UPLOADED");
        assertThat(objectExists(recent)).isTrue();
    }

    @Test
    void uc006_validatedButUnlinkedIsKeptFor7Days() throws Exception {
        UUID young = validated(aged(sellerUpload(), Duration.ofDays(2)));
        UUID old = validated(aged(staffUpload(), Duration.ofDays(8)));

        run();

        assertThat(row(young)).containsEntry("status", "UPLOADED");
        assertThat(row(old)).containsEntry("status", "DELETED");
        // TL-37: a staff upload is not recorded with the seller-visible action
        assertThat(audits(old, "_DELETED")).singleElement().satisfies(data -> {
            assertThat(data.path("action").asString()).isEqualTo("STAFF_ATTACHMENT_DELETED");
            assertThat(data.path("details").path("validated").asBoolean()).isTrue();
        });
    }

    @Test
    void uc006_br2_linkedIsNeverDeleted() throws Exception {
        UUID linked = staffUpload();
        link(linked);
        aged(linked, Duration.ofDays(30));

        run();

        assertThat(row(linked)).containsEntry("status", "LINKED");
        assertThat(objectExists(linked)).isTrue();
    }

    @Test
    void uc006_br4_uploadNeverCompletedIsFailedAfter1HourWithoutAudit() throws Exception {
        UUID stale = sellerUpload();
        backToUploading(stale);
        aged(stale, Duration.ofMinutes(61));
        UUID running = sellerUpload();
        backToUploading(running);
        aged(running, Duration.ofMinutes(59));

        run();

        assertThat(row(stale)).containsEntry("status", "DELETED").containsEntry("deletion_reason", "UPLOAD_FAILED")
                .containsEntry("deleted_by", null).containsEntry("object_deleted_at", Timestamp.from(NOW));
        assertThat(objectExists(stale)).isFalse();
        assertThat(audits(stale, "_DELETED")).isEmpty();
        assertThat(row(running)).containsEntry("status", "UPLOADING");
        assertThat(objectExists(running)).isTrue();
    }

    @Test
    void uc006_a2_storageDownLeavesThePurgeToTheNextRun() throws Exception {
        UUID orphan = aged(sellerUpload(), Duration.ofHours(25));
        UUID byUser = sellerUpload();
        doThrow(SdkClientException.create("storage is down")).when(s3).deleteObject(any(DeleteObjectRequest.class));
        remove(sellerToken(), byUser).andExpect(status().isNoContent());

        run();

        for (UUID id : List.of(orphan, byUser)) {
            assertThat(row(id)).containsEntry("status", "DELETED").containsEntry("object_deleted_at", null);
        }
        reset(s3);
        assertThat(objectExists(orphan)).isTrue();

        run();

        for (UUID id : List.of(orphan, byUser)) {
            assertThat(row(id).get("object_deleted_at")).isNotNull();
            assertThat(objectExists(id)).isFalse();
        }
        assertThat(audits(orphan, "_DELETED")).hasSize(1);
    }

    @Test
    void uc006_worksThroughSeveralBatches() throws Exception {
        List<UUID> ids = orphans(5);

        job(2).run();

        assertThat(ids).allSatisfy(id -> {
            assertThat(row(id)).containsEntry("status", "DELETED");
            assertThat(row(id).get("object_deleted_at")).isNotNull();
        });
    }

    @Test
    void uc006_twoInstancesDeleteAndAuditEachRowOnce() throws Exception {
        List<UUID> ids = orphans(20);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var runs = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 2; i++) {
                runs.add(executor.submit(() -> {
                    start.await();
                    job(3).run();
                    return null;
                }));
            }
            start.countDown();
            for (var result : runs) {
                result.get(60, TimeUnit.SECONDS);
            }
        }

        assertThat(ids).allSatisfy(id -> {
            assertThat(row(id)).containsEntry("status", "DELETED");
            assertThat(audits(id, "_DELETED")).hasSize(1);
        });
    }

    @Test
    void uc006_a1_rowHeldByAnotherTransactionIsSkippedAndCheckedAgain() throws Exception {
        UUID held = aged(sellerUpload(), Duration.ofHours(25));
        UUID free = aged(sellerUpload(), Duration.ofHours(25));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var validation = executor.submit(() -> transactions.executeWithoutResult(tx -> {
                validated(held); // as the validation does: the row is locked until commit
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            run(); // does not wait for the lock

            assertThat(row(free)).containsEntry("status", "DELETED");
            assertThat(row(held)).containsEntry("status", "UPLOADED");
            release.countDown();
            validation.get(30, TimeUnit.SECONDS);
        }

        run();

        assertThat(row(held)).containsEntry("status", "UPLOADED"); // validated now, so 7 days
    }

    private List<UUID> orphans(int count) throws Exception {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < count; i++) {
            ids.add(aged(sellerUpload(), Duration.ofHours(25)));
        }
        return ids;
    }
}
