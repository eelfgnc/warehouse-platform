package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentResponse;
import com.wfp.attachment.attachment.dto.UploadAttachmentForm;
import com.wfp.attachment.common.error.dto.ProblemResponse;
import com.wfp.attachment.common.idempotency.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/attachments")
@Tag(name = "attachments")
@SecurityRequirement(name = "bearer-jwt")
@RequiredArgsConstructor
public class AttachmentController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final AttachmentUploadService uploads;
    private final AttachmentReadService reads;
    private final AttachmentDeleteService deletes;

    @GetMapping("/{attachmentId}")
    @PreAuthorize("hasAnyRole('SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')")
    @Operation(operationId = "getAttachment", summary = "Metadata of an attachment")
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AttachmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    AttachmentResponse getAttachment(@PathVariable UUID attachmentId) {
        return reads.metadata(attachmentId);
    }

    @GetMapping("/{attachmentId}/content")
    @PreAuthorize("hasAnyRole('SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')")
    @Operation(operationId = "getAttachmentContent", summary = "Download the file of an attachment")
    @ApiResponse(responseCode = "200", description = "The file, streamed with its stored content type",
            headers = @Header(name = "Content-Disposition", schema = @Schema(type = "string")),
            content = {
                @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "image/webp", schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))})
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "SERVICE_UNAVAILABLE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    void getAttachmentContent(@PathVariable UUID attachmentId, HttpServletResponse response) {
        reads.download(attachmentId, response);
    }

    @DeleteMapping("/{attachmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')")
    @Operation(operationId = "deleteAttachment", summary = "Delete an unlinked attachment")
    @ApiResponse(responseCode = "204", description = "Deleted", content = @Content)
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "ATTACHMENT_LINKED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    void deleteAttachment(@PathVariable UUID attachmentId) {
        deletes.delete(attachmentId);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SELLER', 'WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER', 'ADMIN')")
    @Operation(operationId = "uploadAttachment", summary = "Upload a photo or PDF",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = UploadAttachmentForm.class))))
    @ApiResponse(responseCode = "201", description = "Stored",
            headers = @Header(name = "Location", schema = @Schema(type = "string")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AttachmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED (Idempotency-Key), MALFORMED_REQUEST", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "413", description = "FILE_TOO_LARGE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "415", description = "UNSUPPORTED_MEDIA_TYPE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, SELLER_ID_REQUIRED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "SERVICE_UNAVAILABLE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> uploadAttachment(
            @Parameter(hidden = true) @RequestParam(name = "file", required = false) MultipartFile file,
            @Parameter(hidden = true) @RequestParam(name = "sellerId", required = false) String sellerId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest request) {
        return uploads.upload(file, sellerId, idempotencyKey, request.getRequestURI());
    }
}
