package com.wfp.attachment.attachment;

import com.wfp.attachment.common.error.ApiException;
import com.wfp.attachment.common.security.CurrentUser;
import com.wfp.attachment.common.security.Roles;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Who sees an attachment (data model section 6). Everything a caller may not see is the same
 * {@code 404}, so the answer never tells whether it exists.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AttachmentAccess {

    /**
     * Staff and Admin see every uploaded or linked attachment. A seller sees those of the own seller: own uploads,
     * and staff uploads only once linked (TL-30, PO-2).
     */
    static boolean canRead(CurrentUser user, Attachment attachment) {
        if (!attachment.isVisible()) {
            return false;
        }
        return !user.isSeller() || attachment.getSellerId().equals(user.requireSellerId())
                && (Roles.SELLER.equals(attachment.getUploadedByRole())
                        || attachment.getStatus() == AttachmentStatus.LINKED);
    }

    static ApiException notFound() {
        return ApiException.notFound("The attachment does not exist.");
    }
}
