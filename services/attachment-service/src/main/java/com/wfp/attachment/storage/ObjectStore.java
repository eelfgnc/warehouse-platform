package com.wfp.attachment.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** The bytes of the attachments in the bucket (ADR-0011). Keys never contain anything a user typed. */
@Component
@RequiredArgsConstructor
public class ObjectStore {

    private final S3Client s3;
    private final StorageProperties storage;

    /**
     * Streams the object to storage; the store verifies the checksum. Throws a {@link RuntimeException} when it did
     * not confirm the write (the object may or may not exist then).
     */
    public void put(String key, String contentType, long size, String checksumSha256, InputStreamSource source) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(storage.bucket())
                .key(key)
                .contentType(contentType)
                .contentLength(size)
                .checksumSHA256(Base64.getEncoder().encodeToString(HexFormat.of().parseHex(checksumSha256)))
                .build();
        // The SDK asks for a new stream for every attempt and leaves closing them to us.
        List<InputStream> opened = new ArrayList<>();
        try {
            s3.putObject(request, RequestBody.fromContentProvider(() -> {
                try {
                    InputStream stream = source.getInputStream();
                    opened.add(stream);
                    return stream;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, size, contentType));
        } finally {
            opened.forEach(ObjectStore::close);
        }
    }

    /**
     * Opens the object for reading; the caller streams and closes it (or aborts it, to drop the connection).
     * Throws {@link ObjectMissingException} when there is no such object and another {@link RuntimeException} when
     * the store cannot be reached.
     */
    public ResponseInputStream<GetObjectResponse> open(String key) {
        try {
            return s3.getObject(GetObjectRequest.builder().bucket(storage.bucket()).key(key).build());
        } catch (NoSuchKeyException e) {
            throw new ObjectMissingException(e);
        }
    }

    /** Removes the object; an object that does not exist counts as removed. */
    public void delete(String key) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(storage.bucket()).key(key).build());
    }

    private static void close(InputStream stream) {
        try {
            stream.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
