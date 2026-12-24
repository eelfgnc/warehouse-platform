package com.wfp.attachment.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.attachment.support.IntegrationTestBase;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/** The configured client against the pinned MinIO image, with the checksums the SDK sends by default. */
class ObjectStorageIntegrationTest extends IntegrationTestBase {

    private static final byte[] CONTENT = "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8);

    @Autowired
    S3Client s3;

    @Autowired
    StorageProperties storage;

    @Test
    void storesReadsAndDeletesAnObjectFromBytes() {
        storesReadsAndDeletes(RequestBody.fromBytes(CONTENT));
    }

    /** A stream is sent in signed chunks with a trailing checksum, unlike a byte array. */
    @Test
    void storesReadsAndDeletesAnObjectFromAStream() {
        storesReadsAndDeletes(RequestBody.fromInputStream(new ByteArrayInputStream(CONTENT), CONTENT.length));
    }

    private void storesReadsAndDeletes(RequestBody body) {
        String bucket = storage.bucket();
        String key = UUID.randomUUID() + "/" + UUID.randomUUID();

        s3.putObject(r -> r.bucket(bucket).key(key).contentType("application/pdf"), body);

        var stored = s3.getObjectAsBytes(r -> r.bucket(bucket).key(key));
        assertThat(stored.asByteArray()).isEqualTo(CONTENT);
        assertThat(stored.response().contentType()).isEqualTo("application/pdf");

        s3.deleteObject(r -> r.bucket(bucket).key(key));

        assertThatThrownBy(() -> s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)))
                .isInstanceOf(NoSuchKeyException.class);
    }
}
