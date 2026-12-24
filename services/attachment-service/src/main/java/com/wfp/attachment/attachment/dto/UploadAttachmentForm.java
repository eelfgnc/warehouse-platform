package com.wfp.attachment.attachment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** Documentation of the multipart form of the upload (TL-14); the controller binds the parts itself. */
public record UploadAttachmentForm(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", format = "binary",
                description = "JPEG, PNG, WebP or PDF, 1 byte to 10485760 bytes") String file,
        @Schema(description = "Owning seller. Required for staff and Admin; a seller may only send their own") UUID sellerId) {
}
