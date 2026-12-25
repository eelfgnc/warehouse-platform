package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.support.TestTokens;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.JsonNode;

/**
 * UC-ATTACHMENT-002 end to end against PostgreSQL and MinIO; "ac<n>" is its n-th acceptance criterion. A real
 * server port is used where the behaviour of the connection matters.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AttachmentReadIntegrationTest extends AttachmentApiTestBase {

    private static final List<String> STAFF = List.of(Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.ADMIN);

    @LocalServerPort int port;

    @Test
    void ac1_ac5_sellerReadsOwnUploadedAttachment_withTheRoleButNoUserId() throws Exception {
        UUID id = sellerUpload();

        metadata(sellerToken(), id).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.fileName").value("label.png"))
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andExpect(jsonPath("$.sizeBytes").value(64))
                .andExpect(jsonPath("$.checksumSha256").exists())
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.uploadedByRole").value("SELLER"))
                .andExpect(jsonPath("$.uploadedBy").doesNotExist())
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.linkedAt").doesNotExist())
                .andExpect(jsonPath("$.resourceType").doesNotExist())
                .andExpect(jsonPath("$.resourceId").doesNotExist())
                .andExpect(jsonPath("$.lastValidatedAt").doesNotExist())
                .andExpect(jsonPath("$.version").value(1));
        fileContent(sellerToken(), id).andExpect(status().isOk());
    }

    @Test
    void ac2_staffReadTheSameAttachmentAndSeeTheUploader() throws Exception {
        UUID id = sellerUpload();

        for (String role : STAFF) {
            metadata(staffToken(role, OTHER_USER), id).andExpect(status().isOk())
                    .andExpect(jsonPath("$.uploadedBy").value(TestTokens.USER_ID.toString()));
            fileContent(staffToken(role, OTHER_USER), id).andExpect(status().isOk());
        }
    }

    @Test
    void ac3_ac11_sellerReadsALinkedStaffPhoto_withTheFirstReference() throws Exception {
        UUID id = staffUpload();
        link(id);
        UUID first = UUID.randomUUID();
        reference(id, "INBOUND_SHIPMENT", first, Instant.parse("2020-01-01T00:00:00Z"));
        reference(id, "QUARANTINE_LOT", UUID.randomUUID(), Instant.parse("2021-01-01T00:00:00Z"));

        JsonNode seen = body(metadata(sellerToken(), id).andExpect(status().isOk()));
        assertThat(seen.path("linked").asBoolean()).isTrue();
        assertThat(seen.path("linkedAt").asString()).isNotBlank();
        assertThat(seen.path("resourceType").asString()).isEqualTo("INBOUND_SHIPMENT");
        assertThat(seen.path("resourceId").asString()).isEqualTo(first.toString());
        assertThat(seen.path("uploadedByRole").asString()).isEqualTo("WAREHOUSE_WORKER");
        assertThat(seen.has("uploadedBy")).isFalse();
        fileContent(sellerToken(), id).andExpect(status().isOk())
                .andExpect(content().bytes(TestFiles.jpeg(64)));
    }

    @Test
    void ac4_unlinkedStaffUploadDoesNotExistForTheSeller() throws Exception {
        UUID id = staffUpload();

        assertNotFound(sellerToken(), id);
        metadata(staffToken(Roles.WAREHOUSE_MANAGER), id).andExpect(status().isOk());
        fileContent(staffToken(Roles.WAREHOUSE_MANAGER), id).andExpect(status().isOk());
    }

    @Test
    void ac6_anotherSellersAttachmentIsNotFound_linkedOrNot() throws Exception {
        UUID own = sellerUpload();
        UUID linked = staffUpload();
        link(linked);

        assertNotFound(sellerToken(UUID.randomUUID()), own);
        assertNotFound(sellerToken(UUID.randomUUID()), linked);
    }

    @Test
    void ac7_e1_deletedUploadingAndUnknownAreNotFoundForEveryone() throws Exception {
        UUID deleted = sellerUpload();
        remove(sellerToken(), deleted).andExpect(status().isNoContent());
        UUID uploading = sellerUpload();
        backToUploading(uploading);

        for (UUID id : List.of(deleted, uploading, UUID.randomUUID())) {
            assertNotFound(sellerToken(), id);
            for (String role : STAFF) {
                assertNotFound(staffToken(role), id);
            }
        }
    }

    @Test
    void ac10_contentHasStoredTypeSizeChecksumAndSafeHeaders() throws Exception {
        byte[] bytes = TestFiles.jpeg(3 * 1024 * 1024);
        UUID id = upload(sellerToken(), "damage.jpg", "image/jpeg", bytes);

        HttpResponse<byte[]> response = download(sellerToken(), id);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(headerOf(response, HttpHeaders.CONTENT_TYPE)).isEqualTo("image/jpeg");
        assertThat(headerOf(response, HttpHeaders.CONTENT_LENGTH)).isEqualTo(Long.toString(bytes.length));
        assertThat(headerOf(response, HttpHeaders.CONTENT_DISPOSITION)).isEqualTo("inline; filename=\"damage.jpg\"");
        assertThat(headerOf(response, "X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headerOf(response, "Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        assertThat(headerOf(response, HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(response.headers().allValues("X-Content-Type-Options")).hasSize(1);
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response.body())))
                .isEqualTo(body(metadata(sellerToken(), id)).path("checksumSha256").asString());
    }

    @Test
    void ac10_hostileAndNonAsciiFileNamesStayOneParameter_andPdfIsNotSandboxed() throws Exception {
        for (String name : List.of("a\"; filename=evil.html; x=\".pdf", "fatura şğı €.pdf", "100%;\\'.pdf")) {
            UUID id = upload(sellerToken(), name, "application/pdf", TestFiles.pdf(40));
            String stored = body(metadata(sellerToken(), id)).path("fileName").asString();

            String disposition = fileContent(sellerToken(), id).andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                    .andExpect(header().doesNotExist("Content-Security-Policy"))
                    .andReturn().getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);

            assertThat(disposition).startsWith("inline; filename=").matches("\\p{ASCII}+");
            assertThat(ContentDisposition.parse(disposition).getFilename()).isEqualTo(stored);
        }
    }

    @Test
    void ac8_e2_storageDownOrObjectMissingOrTruncated_is503WithoutDetails() throws Exception {
        UUID missing = sellerUpload();
        removeObject(missing);
        assertUnavailable(fileContent(sellerToken(), missing));
        metadata(sellerToken(), missing).andExpect(status().isOk());

        UUID id = sellerUpload();
        doThrow(SdkClientException.create("connect to minio:9000 refused")).when(s3)
                .getObject(any(GetObjectRequest.class));
        assertUnavailable(fileContent(sellerToken(), id));

        doAnswer(invocation -> object(new ByteArrayInputStream(new byte[10]), () -> { })).when(s3)
                .getObject(any(GetObjectRequest.class));
        assertUnavailable(fileContent(sellerToken(), id)); // shorter than the row says
        fileContent(sellerToken(), id).andExpect(header().exists("X-Correlation-Id"));

        doAnswer(invocation -> new ResponseInputStream<>(GetObjectResponse.builder().contentLength(1000L).build(),
                AbortableInputStream.create(new ByteArrayInputStream(new byte[1000])))).when(s3)
                .getObject(any(GetObjectRequest.class));
        assertUnavailable(fileContent(sellerToken(), id)); // longer than the row says
    }

    @Test
    void attachmentDeletedWhileTheDownloadStarts_isNotFound() throws Exception {
        UUID id = sellerUpload();
        doAnswer(invocation -> {
            jdbc.sql("""
                    UPDATE attachment SET status = 'DELETED', deleted_at = now(), deleted_by = created_by,
                        deletion_reason = 'USER_REQUEST' WHERE id = ?
                    """).param(id).update();
            throw NoSuchKeyException.builder().message("gone").build();
        }).when(s3).getObject(any(GetObjectRequest.class));

        fileContent(sellerToken(), id).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void storageFailureDuringTheDownload_givesABrokenDownloadNotACompleteLookingFile() throws Exception {
        UUID id = upload(sellerToken(), "big.jpg", "image/jpeg", TestFiles.jpeg(1024 * 1024));
        CountDownLatch aborted = new CountDownLatch(1);
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("storage connection reset");
            }
        };
        doAnswer(invocation -> object(
                new SequenceInputStream(new ByteArrayInputStream(new byte[300_000]), failing), aborted::countDown))
                .when(s3).getObject(any(GetObjectRequest.class));

        assertThatThrownBy(() -> download(sellerToken(), id)).isInstanceOf(IOException.class);
        assertThat(aborted.await(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void clientGoingAway_releasesTheStorageConnection() throws Exception {
        UUID id = upload(sellerToken(), "big.jpg", "image/jpeg", TestFiles.jpeg(10_485_760));
        CountDownLatch aborted = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        doAnswer(invocation -> object(new ByteArrayInputStream(new byte[10_485_760]) {
            @Override
            public void close() {
                closed.countDown();
            }
        }, aborted::countDown)).when(s3).getObject(any(GetObjectRequest.class));

        try (Socket socket = new Socket()) {
            socket.setReceiveBufferSize(4096);
            socket.connect(new InetSocketAddress("localhost", port));
            socket.getOutputStream().write(("GET " + URL + "/" + id + "/content HTTP/1.1\r\nHost: localhost\r\n"
                    + "Authorization: " + sellerToken() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            assertThat(socket.getInputStream().readNBytes(1024)).hasSize(1024);
            socket.setSoLinger(true, 0); // reset the connection instead of closing it politely
        }

        assertThat(aborted.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void ac9_e3_nonUuidIdIs400() throws Exception {
        for (ResultActions result : List.of(metadata(sellerToken(), "abc"), fileContent(sellerToken(), "abc"))) {
            result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value("attachmentId"));
        }
    }

    @Test
    void ac12_ac13_e4_missingTokenIs401_otherRolesAre403() throws Exception {
        UUID id = sellerUpload();

        for (ResultActions result : List.of(metadata(null, id), fileContent(null, id), fileContent("Bearer no", id))) {
            result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        String service = TestTokens.bearer(Roles.SERVICE);
        for (ResultActions result : List.of(metadata(service, id), fileContent(service, id))) {
            result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    /** Metadata and content give the same answer, so neither reveals that the attachment exists. */
    private void assertNotFound(String token, UUID id) throws Exception {
        for (ResultActions result : List.of(metadata(token, id), fileContent(token, id))) {
            result.andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                    .andExpect(jsonPath("$.detail").value("The attachment does not exist."))
                    .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
        }
    }

    private void assertUnavailable(ResultActions result) throws Exception {
        result.andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("The file cannot be read at the moment. Try again later."))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
    }

    private static ResponseInputStream<GetObjectResponse> object(InputStream stream, Runnable onAbort) {
        return new ResponseInputStream<>(GetObjectResponse.builder().build(),
                AbortableInputStream.create(stream, onAbort::run));
    }

    private HttpResponse<byte[]> download(String token, UUID id) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + URL + "/" + id + "/content"))
                .header(HttpHeaders.AUTHORIZATION, token).build();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    private static String headerOf(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElse(null);
    }
}
