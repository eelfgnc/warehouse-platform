package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentValidationRequest;
import com.wfp.attachment.attachment.dto.AttachmentValidationResult;
import com.wfp.attachment.common.error.dto.ProblemResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal API, not routed by the gateway: only the forwarded token of a staff user. {@code SELLER} and
 * {@code SERVICE} tokens are refused (TL-25).
 */
@RestController
@RequestMapping("/internal/v1/attachment-validations")
@Tag(name = "internal")
@SecurityRequirement(name = "bearer-jwt")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InternalAttachmentValidationController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final AttachmentValidationService service;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')")
    @Operation(operationId = "validateAttachments", summary = "Which attachments may a record of this seller reference?",
            description = "One result per distinct ID. Unknown, deleted, unfinished and foreign attachments are all "
                    + "just valid = false, which is a 200. The valid ones get lastValidatedAt; nothing is linked.")
    @ApiResponse(responseCode = "200", description = "One result per distinct requested ID", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a staff token (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    List<AttachmentValidationResult> validate(@Valid @RequestBody AttachmentValidationRequest request) {
        return service.validate(UUID.fromString(request.sellerId()),
                request.attachmentIds().stream().map(UUID::fromString).toList());
    }
}
