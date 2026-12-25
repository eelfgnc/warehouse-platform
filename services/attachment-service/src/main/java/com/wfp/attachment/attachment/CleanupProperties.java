package com.wfp.attachment.attachment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Periods of the clean-up job ({@code attachment.cleanup.*}, UC-ATTACHMENT-006 BR-6); the schedule is
 * {@code attachment.cleanup.cron}.
 *
 * @param unvalidatedAfter age at which an unlinked, never validated attachment is deleted
 * @param validatedAfter   age at which a validated but unlinked attachment is deleted
 * @param staleUploadAfter age at which an upload still {@code UPLOADING} counts as failed
 * @param batchSize        rows per transaction
 */
@ConfigurationProperties("attachment.cleanup")
public record CleanupProperties(Duration unvalidatedAfter, Duration validatedAfter, Duration staleUploadAfter,
                                int batchSize) {

    public CleanupProperties {
        if (batchSize < 1) {
            throw new IllegalArgumentException("attachment.cleanup.batch-size must be at least 1");
        }
    }
}
