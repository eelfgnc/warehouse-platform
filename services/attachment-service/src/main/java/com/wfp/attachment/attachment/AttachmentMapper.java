package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentResponse;
import com.wfp.attachment.common.security.CurrentUser;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AttachmentMapper {

    /**
     * UC-ATTACHMENT-002 BR-1: a seller gets the uploader's role only, never a user ID.
     *
     * @param reference first referencing business record, null when not linked
     */
    static AttachmentResponse toResponse(Attachment a, CurrentUser user,
                                         AttachmentRepository.FirstReference reference) {
        return new AttachmentResponse(a.getId(), a.getFileName(), a.getContentType(), a.getSizeBytes(),
                a.getChecksumSha256(), a.getCreatedAt(), a.getUploadedByRole(),
                user.isSeller() ? null : a.getCreatedBy(), a.getStatus() == AttachmentStatus.LINKED,
                a.getLinkedAt(), reference == null ? null : reference.getResourceType(),
                reference == null ? null : reference.getResourceId(), a.getLastValidatedAt(), a.getVersion());
    }
}
