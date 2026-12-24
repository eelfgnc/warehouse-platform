package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.support.IntegrationTestBase;
import com.wfp.attachment.support.TestTokens;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-ATTACHMENT-001 end to end against PostgreSQL and MinIO. A real server port is used for the multipart limits,
 * which MockMvc does not apply.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class AttachmentUploadIntegrationTest extends IntegrationTestBase {

    private static final int MAX = 10_485_760;
    private static final String URL = "/api/v1/attachments";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @MockitoSpyBean S3Client s3;
    @LocalServerPort int port;

    private final UUID seller = UUID.randomUUID();

    @Test
    void ac1_sellerUploadsJpeg_gets201_metadataAndObjectAtSellerSlashId() throws Exception {
        byte[] bytes = TestFiles.jpeg(2 * 1024 * 1024);

        var response = upload(seller(), file("damage.jpg", "image/jpeg", bytes), null, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.fileName").value("damage.jpg"))
                .andExpect(jsonPath("$.sizeBytes").value(bytes.length))
                .andExpect(jsonPath("$.checksumSha256").value(sha256(bytes)))
                .andExpect(jsonPath("$.uploadedByRole").value("SELLER"))
                .andExpect(jsonPath("$.uploadedBy").doesNotExist())
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.version").value(1))
                .andReturn().getResponse();

        String id = json.readTree(response.getContentAsString()).path("id").asString();
        assertThat(response.getHeader("Location")).isEqualTo(URL + "/" + id);
        assertThat(object(seller + "/" + id)).isEqualTo(bytes);
        Map<String, Object> row = row(id);
        assertThat(row).containsEntry("status", "UPLOADED").containsEntry("object_key", seller + "/" + id)
                .containsEntry("seller_id", seller).containsEntry("created_by", TestTokens.USER_ID);
        assertThat(row.get("stored_at")).isNotNull();
    }

    @Test
    void everyAllowedTypeIsAccepted_andTheSameFileTwiceGivesTwoAttachments() throws Exception {
        upload(seller(), file("a.png", "image/png", TestFiles.png(100)), null, null).andExpect(status().isCreated());
        upload(seller(), file("a.webp", "image/webp", TestFiles.webp(100)), null, null).andExpect(status().isCreated());
        upload(seller(), file("a.pdf", "application/pdf", TestFiles.pdf(100)), null, null).andExpect(status().isCreated());
        upload(seller(), file("a.pdf", "application/pdf", TestFiles.pdf(100)), null, null).andExpect(status().isCreated());
        assertThat(rows()).isEqualTo(4); // A1: no deduplication
    }

    @Test
    void ac6_sellerUploadIsAuditedAsSellerVisibleAction() throws Exception {
        String id = id(upload(seller(), file("p.png", "image/png", TestFiles.png(64)), null, null));

        JsonNode data = audit(id);
        assertThat(data.path("action").asString()).isEqualTo("ATTACHMENT_UPLOADED");
        assertThat(data.path("actorId").asString()).isEqualTo(TestTokens.USER_ID.toString());
        assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(data.path("resourceType").asString()).isEqualTo("ATTACHMENT");
        assertThat(data.path("details").path("contentType").asString()).isEqualTo("image/png");
        assertThat(data.path("details").path("sizeBytes").asLong()).isEqualTo(64);
        assertThat(data.path("details").path("fileName").asString()).isEqualTo("p.png");
        assertThat(data.path("details").has("warehouseId")).isFalse();
    }

    @Test
    void ac6_staffUploadsAreAuditedAsStaffAction_andReturnTheUploader() throws Exception {
        for (String role : List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN)) {
            var result = upload(staff(role), file("s.jpg", "image/jpeg", TestFiles.jpeg(32)), seller.toString(), null)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.uploadedByRole").value(role))
                    .andExpect(jsonPath("$.uploadedBy").value(TestTokens.USER_ID.toString()));
            assertThat(audit(id(result)).path("action").asString()).isEqualTo("STAFF_ATTACHMENT_UPLOADED");
        }
    }

    @Test
    void adminWinsOverTheSellerRole() throws Exception {
        String token = TestTokens.bearer(Roles.SELLER, Roles.ADMIN);
        upload(token, file("s.jpg", "image/jpeg", TestFiles.jpeg(32)), seller.toString(), null)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.uploadedByRole").value("ADMIN"));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void ac2_e4_staffWithoutSellerId_gets422SellerIdRequired() throws Exception {
        for (String sellerId : new String[] {null, " "}) {
            upload(staff(Roles.WAREHOUSE_WORKER), file("a.png", "image/png", TestFiles.png(20)), sellerId, null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("SELLER_ID_REQUIRED"))
                    .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        }
        upload(staff(Roles.WAREHOUSE_WORKER), file("a.png", "image/png", TestFiles.png(20)), "1-1-1-1-1", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void e5_sellerMayOnlyNameThemselves() throws Exception {
        upload(seller(), file("a.png", "image/png", TestFiles.png(20)), UUID.randomUUID().toString(), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        assertThat(rows()).isZero();
        upload(seller(), file("a.png", "image/png", TestFiles.png(20)), seller.toString(), null)
                .andExpect(status().isCreated());
    }

    @Test
    void ac3_e1_exactlyTenMiBIsAccepted_oneByteMoreIs413() throws Exception {
        HttpResponse<String> accepted = send(seller(), "max.jpg", "image/jpeg", TestFiles.jpeg(MAX));
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(201);
        assertThat(rows()).isEqualTo(1);

        assertTooLarge(send(seller(), "over.jpg", "image/jpeg", TestFiles.jpeg(MAX + 1)));
        // Above the request limit: rejected from the Content-Length, and the client still receives the answer.
        assertTooLarge(send(seller(), "huge.jpg", "image/jpeg", TestFiles.jpeg(MAX + 1_200_000)));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void ac3_theServiceChecksTheSizeItself() throws Exception {
        upload(seller(), file("over.jpg", "image/jpeg", TestFiles.jpeg(MAX + 1)), null, null)
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));
        assertThat(rows()).isZero();
    }

    @Test
    void ac4_e2_contentThatIsNotTheDeclaredAllowedType_gets415AndNoRow() throws Exception {
        for (MockMultipartFile file : List.of(
                file("renamed.pdf", "application/pdf", TestFiles.png(50)),
                file("setup.exe", "application/octet-stream", TestFiles.exe(50)),
                file("fake.jpg", "image/jpeg", TestFiles.exe(50)),
                file("page.png", "image/png", "<html></html>".getBytes(StandardCharsets.UTF_8)),
                file("untyped.png", null, TestFiles.png(50)),
                file("odd.png", "not a type", TestFiles.png(50)),
                file("wild.png", "image/*", TestFiles.png(50)))) {
            upload(seller(), file, null, null)
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        }
        assertThat(rows()).isZero();
    }

    @Test
    void e3_emptyOrMissingFile_gets422() throws Exception {
        upload(seller(), file("a.png", "image/png", new byte[0]), null, null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("file"));
        upload(seller(), new MockMultipartFile("other", "a.png", "image/png", TestFiles.png(20)), null, null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("file"));
    }

    @Test
    void ac7_e9_sanitisedNameLongerThan255_gets422_andHostileNamesNeverReachTheKey() throws Exception {
        upload(seller(), file("a".repeat(252) + ".png", "image/png", TestFiles.png(20)), null, null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("file"));
        upload(seller(), file("..\u202E", "image/png", TestFiles.png(20)), null, null)
                .andExpect(status().isUnprocessableContent());

        var result = upload(seller(), file("../../x/\u202Egnp\r\n.png", "image/png", TestFiles.png(20)), null, null)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.fileName").value("gnp.png"));
        assertThat(row(id(result)).get("object_key")).isEqualTo(seller + "/" + id(result));
    }

    @Test
    void longNonAsciiNameOfValidLengthPassesTheMultipartParser() throws Exception {
        String name = "ş".repeat(250) + ".png";

        HttpResponse<String> response = send(seller(), name, "image/png", TestFiles.png(20));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(json.readTree(response.body()).path("fileName").asString()).isEqualTo(name);
    }

    @Test
    void unreadableMultipartBody_isAProblemNotA500() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + URL))
                .header(HttpHeaders.AUTHORIZATION, seller())
                .header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=xyz")
                .POST(HttpRequest.BodyPublishers.ofString("--xyz\r\nContent-Disposition: form-data; name=\"file\""))
                .build();
        var response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void ac5_e6_storageDown_gets503_rowDeletedAsUploadFailed_noAudit_keyReleased(CapturedOutput output) throws Exception {
        doThrow(SdkClientException.create("connection refused")).when(s3)
                .putObject(any(PutObjectRequest.class), any(RequestBody.class));
        String key = UUID.randomUUID().toString();
        MockMultipartFile file = file("private-name.png", "image/png", TestFiles.png(20));

        upload(seller(), file, null, key)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        Map<String, Object> row = jdbc.sql("SELECT * FROM attachment WHERE seller_id = ?").param(seller)
                .query().singleRow();
        assertThat(row).containsEntry("status", "DELETED").containsEntry("deletion_reason", "UPLOAD_FAILED")
                .containsEntry("deleted_by", TestTokens.USER_ID).containsEntry("updated_by", null)
                .containsEntry("object_deleted_at", null);
        assertThat(auditCount()).isZero();
        assertThat(keyRecords(key)).isZero();
        assertThat(output).doesNotContain("private-name");

        org.mockito.Mockito.reset(s3);
        upload(seller(), file, null, key).andExpect(status().isCreated());
    }

    @Test
    void databaseFailureAfterTheWrite_leavesAnInvisibleUploadingRowForTheCleanup() throws Exception {
        executeAsOwner("""
                CREATE FUNCTION fail_audit() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN IF NEW.payload::text LIKE '%%%s%%' THEN RAISE EXCEPTION 'boom'; END IF; RETURN NEW; END $$;
                CREATE TRIGGER fail_audit BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION fail_audit();
                """.formatted(seller));
        String key = UUID.randomUUID().toString();
        try {
            upload(seller(), file("a.png", "image/png", TestFiles.png(20)), null, key)
                    .andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_audit ON outbox_event; DROP FUNCTION fail_audit()");
        }

        Map<String, Object> row = jdbc.sql("SELECT * FROM attachment WHERE seller_id = ?").param(seller)
                .query().singleRow();
        assertThat(row).containsEntry("status", "UPLOADING").containsEntry("stored_at", null);
        assertThat(object((String) row.get("object_key"))).hasSize(20); // never an object without a row
        assertThat(auditCount()).isZero();
        assertThat(keyRecords(key)).isZero();
    }

    @Test
    void ac8_a2_replayWithTheSameKeyAndFile_returnsTheSameAttachment() throws Exception {
        String key = UUID.randomUUID().toString();
        MockMultipartFile file = file("a.png", "image/png", TestFiles.png(20));
        var first = upload(seller(), file, null, key).andExpect(status().isCreated()).andReturn().getResponse();

        var second = upload(seller(), file, null, key).andExpect(status().isCreated())
                .andExpect(header().string("Location", first.getHeader("Location"))).andReturn().getResponse();

        assertThat(json.readTree(second.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(rows()).isEqualTo(1);
        assertThat(auditCount()).isEqualTo(1);
    }

    @Test
    void e7_sameKeyWithAnotherFileNameContentOrSeller_gets422() throws Exception {
        String key = UUID.randomUUID().toString();
        String token = staff(Roles.WAREHOUSE_WORKER);
        upload(token, file("a.png", "image/png", TestFiles.png(20)), seller.toString(), key)
                .andExpect(status().isCreated());

        for (ResultActions reused : List.of(
                upload(token, file("b.png", "image/png", TestFiles.png(20)), seller.toString(), key),
                upload(token, file("a.png", "image/png", TestFiles.png(21)), seller.toString(), key),
                upload(token, file("a.png", "image/png", TestFiles.png(20)), UUID.randomUUID().toString(), key))) {
            reused.andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        }
        upload(seller(), file("a.png", "image/png", TestFiles.png(20)), null, "not-a-uuid")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
    }

    @Test
    void ac8_sameKeyWhileTheFirstUploadIsRunning_gets409() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            writing.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        String key = UUID.randomUUID().toString();
        MockMultipartFile file = file("a.png", "image/png", TestFiles.png(20));

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> upload(seller(), file, null, key).andReturn().getResponse().getStatus());
            try {
                assertThat(writing.await(30, TimeUnit.SECONDS)).isTrue();
                upload(seller(), file, null, key)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_IN_PROGRESS"));
            } finally {
                release.countDown();
            }
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(201);
        }
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void e8_missingTokenIs401_otherRolesAre403() throws Exception {
        MockMultipartFile file = file("a.png", "image/png", TestFiles.png(20));
        upload(null, file, null, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        upload("Bearer nonsense", file, null, null).andExpect(status().isUnauthorized());
        upload(TestTokens.bearer(Roles.SERVICE), file, seller.toString(), null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        upload("Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER), null, null),
                file, null, null).andExpect(status().isUnauthorized()); // a seller token without seller_id is invalid
        assertThat(rows()).isZero();
    }

    private String seller() {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER), seller.toString(), null);
    }

    private String staff(String role) {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(role), null, null);
    }

    private static MockMultipartFile file(String name, String type, byte[] bytes) {
        return new MockMultipartFile("file", name, type, bytes);
    }

    private ResultActions upload(String token, MockMultipartFile file, String sellerId, String key) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(URL);
        request.file(file);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (sellerId != null) {
            request.param("sellerId", sellerId);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private HttpResponse<String> send(String token, String name, String type, byte[] bytes)
            throws IOException, InterruptedException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--xyz\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"\r\n"
                + "Content-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write("\r\n--xyz--\r\n".getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + URL))
                .header(HttpHeaders.AUTHORIZATION, token)
                .header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=xyz")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void assertTooLarge(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(413);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("FILE_TOO_LARGE");
    }

    private String id(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("id").asString();
    }

    private byte[] object(String key) throws NoSuchKeyException {
        return s3.getObjectAsBytes(request -> request.bucket("warehouse-attachments").key(key)).asByteArray();
    }

    private Map<String, Object> row(String id) {
        return jdbc.sql("SELECT * FROM attachment WHERE id = ?").param(UUID.fromString(id)).query().singleRow();
    }

    private long rows() {
        return jdbc.sql("SELECT count(*) FROM attachment WHERE seller_id = ?").param(seller).query(Long.class).single();
    }

    private long auditCount() {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload::text LIKE ?")
                .param("%" + seller + "%").query(Long.class).single();
    }

    private long keyRecords(String key) {
        return jdbc.sql("SELECT count(*) FROM idempotency_record WHERE idempotency_key = ?").param(key)
                .query(Long.class).single();
    }

    private JsonNode audit(String id) {
        return json.readTree(jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ?").param(id)
                .query(String.class).single()).path("data");
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
