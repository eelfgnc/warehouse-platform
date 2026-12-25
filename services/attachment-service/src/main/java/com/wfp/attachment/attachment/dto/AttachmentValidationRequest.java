package com.wfp.attachment.attachment.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Body of the reference validation (UC-ATTACHMENT-004). The IDs are read as text, so that a value that is no UUID is
 * the {@code 422 VALIDATION_FAILED} of E1 with its field path, not the {@code 400} of a wrong JSON type.
 *
 * @param sellerId      seller of the business record that wants to reference the attachments
 * @param attachmentIds at most 100 per call, repeated values included (TL-12)
 */
public record AttachmentValidationRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid")
        @NotNull @Pattern(regexp = AttachmentValidationRequest.UUID_FORMAT) String sellerId,
        @ArraySchema(schema = @Schema(format = "uuid"),
                arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
        @NotNull @Size(min = 1, max = 100) List<@NotNull @Pattern(regexp = UUID_FORMAT) String> attachmentIds) {

    static final String UUID_FORMAT =
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
}
