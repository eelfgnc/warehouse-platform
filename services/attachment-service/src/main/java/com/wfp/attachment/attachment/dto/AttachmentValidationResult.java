package com.wfp.attachment.attachment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * The answer for one requested ID (UC-ATTACHMENT-004). It says nothing about why an ID is not valid (BR-1).
 */
public record AttachmentValidationResult(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attachmentId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean valid) {
}
