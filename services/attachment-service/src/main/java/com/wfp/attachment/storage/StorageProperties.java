package com.wfp.attachment.storage;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the bytes of the attachments live ({@code attachment.storage.*}, ADR-0011). */
@ConfigurationProperties("attachment.storage")
public record StorageProperties(URI endpoint, String region, String bucket, String accessKey, String secretKey) {
}
