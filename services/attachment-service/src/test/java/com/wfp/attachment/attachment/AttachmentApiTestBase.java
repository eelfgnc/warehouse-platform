package com.wfp.attachment.attachment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.support.IntegrationTestBase;
import com.wfp.attachment.support.TestTokens;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rows are created through the upload API. Nothing links attachments yet (UC-ATTACHMENT-005), so linked ones are
 * seeded in the database the way that use case describes them.
 */
abstract class AttachmentApiTestBase extends IntegrationTestBase {

    static final String URL = "/api/v1/attachments";
    static final UUID OTHER_USER = UUID.fromString("0198c3a0-0000-7000-8000-000000000002");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @MockitoSpyBean S3Client s3;

    final UUID seller = UUID.randomUUID();

    String sellerToken() {
        return sellerToken(seller);
    }

    static String sellerToken(UUID sellerId) {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER),
                sellerId.toString(), null);
    }

    static String staffToken(String role) {
        return staffToken(role, TestTokens.USER_ID);
    }

    static String staffToken(String role, UUID userId) {
        return "Bearer " + TestTokens.token(userId.toString(), List.of(role), null, null);
    }

    UUID upload(String token, String name, String type, byte[] bytes) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(URL);
        request.file(new MockMultipartFile("file", name, type, bytes));
        request.param("sellerId", seller.toString());
        request.header(HttpHeaders.AUTHORIZATION, token);
        String body = mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return UUID.fromString(json.readTree(body).path("id").asString());
    }

    UUID sellerUpload() throws Exception {
        return upload(sellerToken(), "label.png", "image/png", TestFiles.png(64));
    }

    UUID staffUpload() throws Exception {
        return upload(staffToken(Roles.WAREHOUSE_WORKER), "packed.jpg", "image/jpeg", TestFiles.jpeg(64));
    }

    /** As UC-ATTACHMENT-005 leaves it: {@code LINKED}, with one reference. */
    void link(UUID id) {
        jdbc.sql("UPDATE attachment SET status = 'LINKED', linked_at = now(), version = version + 1 WHERE id = ?")
                .param(id).update();
        reference(id, "FULFILLMENT_ORDER", UUID.randomUUID(), Instant.now());
    }

    void reference(UUID attachmentId, String type, UUID resourceId, Instant linkedAt) {
        jdbc.sql("""
                INSERT INTO attachment_reference (id, attachment_id, seller_id, resource_type, resource_id,
                    source_event_id, source_event_type, linked_at)
                VALUES (?, ?, ?, ?, ?, ?, 'test.Linked.v1', ?)
                """).params(UUID.randomUUID(), attachmentId, seller, type, resourceId, UUID.randomUUID(),
                Timestamp.from(linkedAt)).update();
    }

    /** An upload that never completed (the API creates such a row only for a moment). */
    void backToUploading(UUID id) {
        jdbc.sql("UPDATE attachment SET status = 'UPLOADING', stored_at = NULL WHERE id = ?").param(id).update();
    }

    ResultActions metadata(String token, Object id) throws Exception {
        var request = get(URL + "/{id}", id);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    ResultActions fileContent(String token, Object id) throws Exception {
        var request = get(URL + "/{id}/content", id);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    ResultActions remove(String token, Object id) throws Exception {
        var request = delete(URL + "/{id}", id);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT * FROM attachment WHERE id = ?").param(id).query().singleRow();
    }

    String key(UUID id) {
        return seller + "/" + id;
    }

    boolean objectExists(UUID id) {
        try {
            s3.headObject(request -> request.bucket("warehouse-attachments").key(key(id)));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    void removeObject(UUID id) {
        s3.deleteObject(request -> request.bucket("warehouse-attachments").key(key(id)));
    }

    List<JsonNode> audits(UUID id, String actionSuffix) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list().stream().map(payload -> json.readTree(payload).path("data"))
                .filter(data -> data.path("action").asString().endsWith(actionSuffix)).toList();
    }
}
