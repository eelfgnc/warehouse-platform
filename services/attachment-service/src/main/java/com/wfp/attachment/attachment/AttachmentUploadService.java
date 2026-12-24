package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentResponse;
import com.wfp.attachment.common.audit.AuditEventPublisher;
import com.wfp.attachment.common.error.ApiException;
import com.wfp.attachment.common.error.FieldViolation;
import com.wfp.attachment.common.idempotency.IdempotencyDecision;
import com.wfp.attachment.common.idempotency.IdempotencyService;
import com.wfp.attachment.common.idempotency.RequestHasher;
import com.wfp.attachment.common.security.CurrentUser;
import com.wfp.attachment.common.security.CurrentUserProvider;
import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.common.util.Ids;
import com.wfp.attachment.storage.ObjectStore;
import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-ATTACHMENT-001. Deliberately two transactions with the storage write between them, and no database connection
 * held while the bytes travel:
 * <ol>
 *   <li>commit the row as {@code UPLOADING}, so every object has a row (BR-7);</li>
 *   <li>write the object;</li>
 *   <li>commit {@code UPLOADED}, the audit event and the idempotency result together.</li>
 * </ol>
 * If the write fails the row becomes {@code DELETED}/{@code UPLOAD_FAILED}. If the process or the database fails
 * after step 1, the row stays {@code UPLOADING} (not visible through the API) for the cleanup of stale uploads,
 * which also removes the object if there is one.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AttachmentUploadService {

    static final String OPERATION = "uploadAttachment";
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final CurrentUserProvider currentUser;
    private final AttachmentRepository attachments;
    private final ObjectStore objects;
    private final AuditEventPublisher audit;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final Clock clock;

    /**
     * @param idempotencyKey may be null
     * @return {@code 201} with the metadata, or the stored response of an earlier request with the same key
     */
    public ResponseEntity<?> upload(MultipartFile file, String sellerIdField, String idempotencyKey, String path) {
        CurrentUser user = currentUser.require();
        UUID sellerId = owningSeller(user, sellerIdField);
        UploadFile upload = UploadFile.check(file);
        if (idempotencyKey == null) {
            return store(user, sellerId, upload, null);
        }
        String hash = hasher.hash(OPERATION, path, json.writeValueAsString(Map.of("sellerId", sellerId,
                "fileName", upload.fileName(), "sha256", upload.checksumSha256())));
        if (idempotency.begin(user.userId(), idempotencyKey, OPERATION, hash)
                instanceof IdempotencyDecision.Replay replay) {
            return ResponseEntity.status(replay.status()).location(URI.create(replay.location()))
                    .contentType(MediaType.APPLICATION_JSON).body(replay.body());
        }
        boolean completed = false;
        try {
            ResponseEntity<?> response = store(user, sellerId, upload, idempotencyKey);
            completed = true;
            return response;
        } finally {
            if (!completed) {
                idempotency.abandon(user.userId(), idempotencyKey);
            }
        }
    }

    private ResponseEntity<AttachmentResponse> store(CurrentUser user, UUID sellerId, UploadFile upload, String key) {
        Attachment row = new Attachment(Ids.newId(), sellerId, upload.fileName(), upload.contentType(),
                upload.sizeBytes(), upload.checksumSha256(), uploaderRole(user), user.userId(), clock.instant());
        transactions.executeWithoutResult(status -> attachments.save(row));
        UUID id = row.getId();
        try {
            objects.put(row.getObjectKey(), upload.contentType(), upload.sizeBytes(), upload.checksumSha256(),
                    upload.source());
        } catch (RuntimeException e) {
            log.warn("Storing attachment {} failed: {}", id, e.toString());
            markFailed(id);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "The file cannot be stored at the moment. Try again later.");
        }
        URI location = URI.create("/api/v1/attachments/" + id);
        AttachmentResponse body = transactions.execute(status -> {
            Attachment stored = attachments.findById(id).orElseThrow();
            stored.markStored(clock.instant());
            attachments.flush(); // the response carries the new version
            audit(stored);
            AttachmentResponse response = response(stored, user);
            if (key != null) {
                idempotency.complete(user.userId(), key, HttpStatus.CREATED.value(),
                        json.writeValueAsString(response), location.toString());
            }
            return response;
        });
        return ResponseEntity.created(location).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private void markFailed(UUID id) {
        try {
            transactions.executeWithoutResult(status ->
                    attachments.findById(id).orElseThrow().markUploadFailed(clock.instant()));
        } catch (RuntimeException e) {
            // The row stays UPLOADING and is left to the cleanup of stale uploads.
            log.error("Attachment {} could not be marked as failed: {}", id, e.toString());
        }
    }

    /** TL-37: only the seller's own uploads are recorded with the seller-visible action. */
    private void audit(Attachment stored) {
        String action = Roles.SELLER.equals(stored.getUploadedByRole())
                ? "ATTACHMENT_UPLOADED" : "STAFF_ATTACHMENT_UPLOADED";
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("contentType", stored.getContentType());
        details.put("sizeBytes", stored.getSizeBytes());
        details.put("fileName", stored.getFileName());
        audit.record(action, "ATTACHMENT", stored.getId(), stored.getSellerId(), details);
    }

    private static UUID owningSeller(CurrentUser user, String field) {
        boolean absent = field == null || field.isBlank();
        UUID requested = null;
        if (!absent) {
            if (!UUID_FORMAT.matcher(field).matches()) {
                throw invalidSellerId("INVALID_FORMAT", "must be a UUID");
            }
            requested = UUID.fromString(field);
        }
        if (user.isSeller()) {
            UUID own = user.requireSellerId();
            if (requested != null && !requested.equals(own)) {
                throw invalidSellerId("MISMATCH", "must be your own seller");
            }
            return own;
        }
        if (requested == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "SELLER_ID_REQUIRED",
                    "Staff must name the seller the file belongs to.",
                    List.of(new FieldViolation("sellerId", "REQUIRED", "is required")));
        }
        return requested;
    }

    private static ApiException invalidSellerId(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                List.of(new FieldViolation("sellerId", code, message)));
    }

    /** The effective role at upload time; {@code ADMIN} wins (data model 3.1). */
    private static String uploaderRole(CurrentUser user) {
        if (user.isAdmin()) {
            return Roles.ADMIN;
        }
        if (user.isSeller()) {
            return Roles.SELLER;
        }
        return user.hasRole(Roles.WAREHOUSE_MANAGER) ? Roles.WAREHOUSE_MANAGER : Roles.WAREHOUSE_WORKER;
    }

    private static AttachmentResponse response(Attachment a, CurrentUser user) {
        return new AttachmentResponse(a.getId(), a.getFileName(), a.getContentType(), a.getSizeBytes(),
                a.getChecksumSha256(), a.getCreatedAt(), a.getUploadedByRole(),
                user.isSeller() ? null : a.getCreatedBy(), a.getStatus() == AttachmentStatus.LINKED,
                a.getLinkedAt(), null, null, a.getLastValidatedAt(), a.getVersion());
    }
}
