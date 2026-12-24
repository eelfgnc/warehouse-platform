package com.wfp.attachment.storage;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the bytes of the attachments live ({@code attachment.storage.*}, ADR-0011).
 *
 * @param callTimeout limit of one storage operation with its retries; below the gateway's 30 s read timeout
 */
@ConfigurationProperties("attachment.storage")
public record StorageProperties(URI endpoint, String region, String bucket, String accessKey, String secretKey,
                                Duration callTimeout) {
}
