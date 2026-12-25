package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * UC-ATTACHMENT-004 end to end against PostgreSQL; "ac<n>" is its n-th acceptance criterion. That the gateway does not
 * route {@code /internal/**} (ac6) is tested in the gateway ({@code internalAndUnknownPathsAreNotRouted}).
 */
class AttachmentValidationIntegrationTest extends AttachmentApiTestBase {

    private static final String VALIDATIONS = "/internal/v1/attachment-validations";

    @Autowired DataSource dataSource;

    private static String worker() {
        return staffToken(Roles.WAREHOUSE_WORKER, OTHER_USER);
    }

    private ResultActions send(String token, String body) throws Exception {
        var request = post(VALIDATIONS).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    private String query(Object sellerId, List<?> ids) {
        return json.writeValueAsString(Map.of("sellerId", sellerId.toString(),
                "attachmentIds", ids.stream().map(Object::toString).toList()));
    }

    private JsonNode validate(UUID sellerId, Object... ids) throws Exception {
        return body(send(worker(), query(sellerId, List.of(ids))).andExpect(status().isOk()));
    }

    private static List<String> answers(JsonNode answer) {
        return answer.valueStream()
                .map(r -> r.path("attachmentId").asString() + " " + r.path("valid").asBoolean()).toList();
    }

    @Test
    void ac1_ownUploadedAttachmentIsValid_andTheValidationIsRecordedButNothingIsLinked() throws Exception {
        UUID id = sellerUpload();
        Map<String, Object> before = row(id);

        JsonNode answer = validate(seller, id);

        assertThat(answer.isArray()).isTrue(); // the callers expect a plain array
        assertThat(answer).singleElement().satisfies(result -> {
            assertThat(result.propertyNames()).containsExactlyInAnyOrder("attachmentId", "valid");
            assertThat(result.path("attachmentId").asString()).isEqualTo(id.toString());
            assertThat(result.path("valid").asBoolean()).isTrue();
        });
        assertThat(row(id)).containsEntry("status", "UPLOADED").containsEntry("updated_by", OTHER_USER)
                .containsEntry("version", (Long) before.get("version") + 1);
        assertThat(row(id).get("last_validated_at")).isNotNull().isEqualTo(row(id).get("updated_at"));
        assertThat(row(id).get("linked_at")).isNull();
        assertThat(body(metadata(worker(), id)).path("lastValidatedAt").asString()).isNotBlank();
        assertThat(audits(id, "")).hasSize(1); // only the upload: a validation is not audited
    }

    @Test
    void ac2_br1_foreignDeletedUnfinishedAndUnknownLookTheSame_andStayUntouched() throws Exception {
        UUID foreign = sellerUpload(); // asked for another seller below
        UUID deleted = sellerUpload();
        remove(sellerToken(), deleted).andExpect(status().isNoContent());
        UUID uploading = sellerUpload();
        backToUploading(uploading);
        UUID unknown = UUID.randomUUID();
        List<UUID> stored = List.of(foreign, deleted, uploading);
        List<Map<String, Object>> before = stored.stream().map(this::row).toList();

        JsonNode asOtherSeller = validate(UUID.randomUUID(), foreign);
        JsonNode asOwner = validate(seller, deleted, uploading, unknown);

        Stream.concat(asOtherSeller.valueStream(), asOwner.valueStream()).forEach(result -> {
            assertThat(result.propertyNames()).containsExactlyInAnyOrder("attachmentId", "valid");
            assertThat(result.path("valid").asBoolean()).isFalse();
        });
        assertThat(answers(asOwner)).containsExactly(deleted + " false", uploading + " false", unknown + " false");
        assertThat(stored.stream().map(this::row).toList()).isEqualTo(before);
    }

    @Test
    void ac3_linkedAttachmentsAreReusable_alsoAfterAnEarlierValidation() throws Exception {
        UUID id = staffUpload();
        link(id);

        assertThat(answers(validate(seller, id))).containsExactly(id + " true");
        var first = (Timestamp) row(id).get("last_validated_at");
        assertThat(answers(validate(seller, id))).containsExactly(id + " true");

        assertThat(row(id)).containsEntry("status", "LINKED");
        assertThat((Timestamp) row(id).get("last_validated_at")).isAfter(first);
    }

    @Test
    void ac4_a1_oneEntryPerDistinctId_inTheOrderAsked_andOnlyValidOnesAreRecorded() throws Exception {
        UUID first = sellerUpload();
        UUID second = staffUpload();
        UUID unknown = UUID.randomUUID();
        long version = (Long) row(first).get("version");

        JsonNode answer = validate(seller, second, unknown, first, second,
                first.toString().toUpperCase(java.util.Locale.ROOT));

        assertThat(answers(answer)).containsExactly(second + " true", unknown + " false", first + " true");
        assertThat(row(first)).containsEntry("version", version + 1);
        assertThat(row(second).get("last_validated_at")).isNotNull();
    }

    @Test
    void ac5_tl12_oneHundredIdsAreAccepted_oneHundredAndOneAreNot() throws Exception {
        List<UUID> ids = Stream.generate(UUID::randomUUID).limit(100).toList();

        send(worker(), query(seller, ids)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(100));

        List<UUID> tooMany = Stream.concat(ids.stream(), Stream.of(ids.getFirst())).toList();
        send(worker(), query(seller, tooMany)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("attachmentIds"));
    }

    @Test
    void ac5_ac8_tl25_onlyStaffTokens_sellerAndServiceAre403_noTokenIs401() throws Exception {
        UUID id = sellerUpload();
        String body = query(seller, List.of(id));

        for (String token : List.of(sellerToken(), staffToken(Roles.SERVICE))) {
            send(token, body).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        for (String token : new String[] {null, "Bearer not-a-jwt"}) {
            send(token, body).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        assertThat(row(id).get("last_validated_at")).isNull();

        // attachments carry no warehouse data, so staff without a warehouse claim may ask too (ADR-0017)
        for (String role : List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)) {
            send(staffToken(role), body).andExpect(status().isOk()).andExpect(jsonPath("$[0].valid").value(true));
        }
    }

    @Test
    void ac7_e1_brokenFieldsAre422WithTheirPath() throws Exception {
        String id = "\"" + UUID.randomUUID() + "\"";
        String sellerField = "\"sellerId\":\"" + seller + "\"";
        Map<String, String> cases = Map.of(
                "{\"attachmentIds\":[" + id + "]}", "sellerId",
                "{\"sellerId\":\"abc\",\"attachmentIds\":[" + id + "]}", "sellerId",
                "{" + sellerField + "}", "attachmentIds",
                "{" + sellerField + ",\"attachmentIds\":[]}", "attachmentIds",
                "{" + sellerField + ",\"attachmentIds\":[" + id + ",null]}", "attachmentIds[1]",
                "{" + sellerField + ",\"attachmentIds\":[" + id + ",\"1-1-1-1-1\"]}", "attachmentIds[1]");

        for (var broken : cases.entrySet()) {
            send(worker(), broken.getKey()).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value(broken.getValue()));
        }
    }

    @Test
    void ac7_e2_malformedJsonAndWrongTypesAre400() throws Exception {
        for (String body : List.of("{", "{\"sellerId\":1,\"attachmentIds\":[]}",
                "{\"sellerId\":\"" + seller + "\",\"attachmentIds\":\"x\"}")) {
            send(worker(), body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
    }

    @Test
    void anAttachmentThatIsBeingDeletedIsNotReportedValidOnceTheDeleteCommits() throws Exception {
        UUID id = sellerUpload();
        String body = query(seller, List.of(id));

        try (Connection deleting = dataSource.getConnection();
                var executor = Executors.newSingleThreadExecutor()) {
            deleting.setAutoCommit(false);
            try (var statement = deleting.createStatement()) {
                statement.execute("UPDATE attachment SET status = 'DELETED', deleted_at = now(), "
                        + "deleted_by = created_by, deletion_reason = 'USER_REQUEST' WHERE id = '" + id + "'");
            }
            var validation = executor.submit(() -> body(send(worker(), body).andExpect(status().isOk())));
            await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.sql("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock' AND query LIKE '%last_validated_at%'
                    """).query(Long.class).single() == 1);
            deleting.commit();

            assertThat(answers(validation.get(10, TimeUnit.SECONDS))).containsExactly(id + " false");
        }
        assertThat(row(id).get("last_validated_at")).isNull();
    }
}
