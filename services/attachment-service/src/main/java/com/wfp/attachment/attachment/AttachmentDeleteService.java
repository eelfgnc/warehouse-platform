package com.wfp.attachment.attachment;

import com.wfp.attachment.common.audit.AuditEventPublisher;
import com.wfp.attachment.common.error.ApiException;
import com.wfp.attachment.common.security.CurrentUser;
import com.wfp.attachment.common.security.CurrentUserProvider;
import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.storage.ObjectStore;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * UC-ATTACHMENT-003. First the row becomes {@code DELETED} (with the audit event), then the object is removed: a
 * failure in between leaves an unused object, never a visible attachment without its file. {@code object_deleted_at}
 * stays empty until the removal is confirmed, so the purge of deleted rows can retry it.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AttachmentDeleteService {

    private final CurrentUserProvider currentUser;
    private final AttachmentRepository attachments;
    private final ObjectStore objects;
    private final AuditEventPublisher audit;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public void delete(UUID id) {
        CurrentUser user = currentUser.require();
        String key = transactions.execute(status -> markDeleted(user, id));
        removeObject(id, key);
    }

    private String markDeleted(CurrentUser user, UUID id) {
        Attachment attachment = attachments.findForUpdate(id)
                .filter(found -> AttachmentAccess.canRead(user, found))
                .orElseThrow(AttachmentAccess::notFound);
        boolean linked = attachment.getStatus() == AttachmentStatus.LINKED;
        if (!user.isAdmin() && !attachment.getCreatedBy().equals(user.userId())
                && !(user.isSeller() && linked)) { // E3: a seller gets 409 for a linked staff upload
            throw new AccessDeniedException("Not the uploader");
        }
        if (linked) {
            throw ApiException.conflict("ATTACHMENT_LINKED",
                    "The attachment is used by a business record and cannot be deleted.");
        }
        attachment.markDeletedByUser(user.userId(), clock.instant());
        // TL-37: only the seller's own uploads are recorded with the seller-visible action.
        String action = Roles.SELLER.equals(attachment.getUploadedByRole())
                ? "ATTACHMENT_DELETED" : "STAFF_ATTACHMENT_DELETED";
        audit.record(action, "ATTACHMENT", id, attachment.getSellerId(),
                Map.of("deletionReason", attachment.getDeletionReason()));
        return attachment.getObjectKey();
    }

    private void removeObject(UUID id, String key) {
        try {
            objects.delete(key);
            transactions.executeWithoutResult(status ->
                    attachments.findById(id).orElseThrow().markObjectDeleted(clock.instant()));
        } catch (RuntimeException e) {
            log.warn("The object of deleted attachment {} is left to the purge: {}", id, e.toString());
        }
    }
}
