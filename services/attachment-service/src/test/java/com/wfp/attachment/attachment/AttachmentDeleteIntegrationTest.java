package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.support.TestTokens;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import tools.jackson.databind.JsonNode;

/** UC-ATTACHMENT-003 end to end against PostgreSQL and MinIO; "ac<n>" is its n-th acceptance criterion. */
class AttachmentDeleteIntegrationTest extends AttachmentApiTestBase {

    @Autowired DataSource dataSource;

    @Test
    void ac1_uploaderDeletes_rowKeptAsTombstone_objectRemoved_audited() throws Exception {
        UUID id = sellerUpload();

        remove(sellerToken(), id).andExpect(status().isNoContent());

        metadata(sellerToken(), id).andExpect(status().isNotFound());
        assertThat(row(id)).containsEntry("status", "DELETED").containsEntry("deletion_reason", "USER_REQUEST")
                .containsEntry("deleted_by", TestTokens.USER_ID).containsEntry("updated_by", TestTokens.USER_ID);
        assertThat(row(id).get("deleted_at")).isNotNull();
        assertThat(row(id).get("object_deleted_at")).isNotNull();
        assertThat(objectExists(id)).isFalse();
        JsonNode audit = audits(id, "_DELETED").getFirst();
        assertThat(audit.path("action").asString()).isEqualTo("ATTACHMENT_DELETED");
        assertThat(audit.path("actorId").asString()).isEqualTo(TestTokens.USER_ID.toString());
        assertThat(audit.path("actorRoles").get(0).asString()).isEqualTo("SELLER");
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("ATTACHMENT");
        assertThat(audit.path("resourceId").asString()).isEqualTo(id.toString());
        assertThat(audit.path("details").path("deletionReason").asString()).isEqualTo("USER_REQUEST");
    }

    @Test
    void tl37_deletingAStaffUploadIsAuditedAsStaffAction_alsoWhenAnAdminDeletesASellerUpload() throws Exception {
        UUID byWorker = staffUpload();
        remove(staffToken(Roles.WAREHOUSE_WORKER), byWorker).andExpect(status().isNoContent());
        assertThat(audits(byWorker, "_DELETED")).singleElement()
                .satisfies(a -> assertThat(a.path("action").asString()).isEqualTo("STAFF_ATTACHMENT_DELETED"));

        UUID bySeller = sellerUpload();
        remove(staffToken(Roles.ADMIN, OTHER_USER), bySeller).andExpect(status().isNoContent());
        assertThat(audits(bySeller, "_DELETED")).singleElement()
                .satisfies(a -> assertThat(a.path("action").asString()).isEqualTo("ATTACHMENT_DELETED"));
    }

    @Test
    void ac2_e1_linkedAttachmentIs409_andNothingChanges() throws Exception {
        UUID own = sellerUpload();
        link(own);
        UUID staff = staffUpload();
        link(staff);

        for (ResultActions result : List.of(remove(sellerToken(), own), remove(staffToken(Roles.ADMIN), own),
                remove(staffToken(Roles.WAREHOUSE_WORKER), staff),
                remove(sellerToken(), staff))) { // E3: readable, but only unlinked attachments are deletable
            result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ATTACHMENT_LINKED"));
        }
        for (UUID id : List.of(own, staff)) {
            assertThat(row(id)).containsEntry("status", "LINKED");
            assertThat(objectExists(id)).isTrue();
            assertThat(audits(id, "_DELETED")).isEmpty();
        }
    }

    @Test
    void ac3_e3_anotherStaffMemberGets403_anAdminMayDelete() throws Exception {
        UUID id = staffUpload();

        for (String role : List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER)) {
            remove(staffToken(role, OTHER_USER), id).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        assertThat(row(id)).containsEntry("status", "UPLOADED");
        remove(staffToken(Roles.ADMIN, OTHER_USER), id).andExpect(status().isNoContent());
        assertThat(row(id)).containsEntry("deleted_by", OTHER_USER);
    }

    @Test
    void ac4_ac5_e2_whatTheCallerCannotSeeIs404() throws Exception {
        UUID own = sellerUpload();
        UUID staff = staffUpload();
        assertNotFound(remove(sellerToken(UUID.randomUUID()), own));
        assertNotFound(remove(sellerToken(), staff)); // unlinked staff upload, TL-30
        assertThat(row(own)).containsEntry("status", "UPLOADED");
        assertThat(row(staff)).containsEntry("status", "UPLOADED");

        assertNotFound(remove(staffToken(Roles.ADMIN), UUID.randomUUID()));
        remove(sellerToken(), own).andExpect(status().isNoContent());
        assertNotFound(remove(sellerToken(), own));
        backToUploading(staff);
        assertNotFound(remove(staffToken(Roles.ADMIN), staff));
    }

    @Test
    void ac6_objectRemovalFailing_stillDeletes_andLeavesTheObjectForThePurge() throws Exception {
        UUID id = sellerUpload();
        doThrow(SdkClientException.create("connection refused")).when(s3)
                .deleteObject(any(DeleteObjectRequest.class));

        remove(sellerToken(), id).andExpect(status().isNoContent());

        assertThat(row(id)).containsEntry("status", "DELETED").containsEntry("object_deleted_at", null);
        metadata(sellerToken(), id).andExpect(status().isNotFound());
        assertThat(audits(id, "_DELETED")).hasSize(1);
    }

    @Test
    void auditFailing_keepsTheAttachmentAndItsObject() throws Exception {
        UUID id = sellerUpload();
        executeAsOwner("""
                CREATE FUNCTION fail_delete_audit() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN IF NEW.subject = '%s' THEN RAISE EXCEPTION 'boom'; END IF; RETURN NEW; END $$;
                CREATE TRIGGER fail_delete_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                    EXECUTE FUNCTION fail_delete_audit();
                """.formatted(id));
        try {
            remove(sellerToken(), id).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_delete_audit ON outbox_event; DROP FUNCTION fail_delete_audit()");
        }

        assertThat(row(id)).containsEntry("status", "UPLOADED");
        assertThat(objectExists(id)).isTrue();
    }

    @Test
    void twoDeletesAtOnce_oneDeletes_theOtherGets404_oneAuditEntry() throws Exception {
        UUID id = sellerUpload();
        Callable<Integer> delete = () -> remove(sellerToken(), id).andReturn().getResponse().getStatus();

        try (var executor = Executors.newFixedThreadPool(2); Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT 1 FROM attachment WHERE id = '" + id + "' FOR UPDATE");
            var first = executor.submit(delete);
            var second = executor.submit(delete);
            awaitBlocked(2);
            holder.commit();

            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 404);
        }
        assertThat(audits(id, "_DELETED")).hasSize(1);
    }

    @Test
    void a1_linkingThatCommitsFirstWins_deleteGets409() throws Exception {
        UUID id = sellerUpload();

        try (var executor = Executors.newSingleThreadExecutor(); Connection linking = dataSource.getConnection()) {
            linking.setAutoCommit(false);
            execute(linking, "UPDATE attachment SET status = 'LINKED', linked_at = now(), version = version + 1 "
                    + "WHERE id = '" + id + "'");
            var delete = executor.submit(() -> remove(sellerToken(), id).andReturn().getResponse().getStatus());
            awaitBlocked(1);
            linking.commit();

            assertThat(delete.get(30, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(row(id)).containsEntry("status", "LINKED");
        assertThat(objectExists(id)).isTrue();
    }

    @Test
    void ac7_ac8_e4_invalidIdTokenAndRole() throws Exception {
        UUID id = sellerUpload();

        remove(sellerToken(), "abc").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        remove(null, id).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        remove(TestTokens.bearer(Roles.SERVICE), id).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(row(id)).containsEntry("status", "UPLOADED");
    }

    private void assertNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("The attachment does not exist."));
    }

    private static void execute(Connection connection, String sql) throws java.sql.SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void awaitBlocked(int sessions) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                """).query(Long.class).single() == sessions);
    }
}
