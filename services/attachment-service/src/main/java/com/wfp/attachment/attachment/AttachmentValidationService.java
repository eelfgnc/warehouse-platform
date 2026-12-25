package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.dto.AttachmentValidationResult;
import com.wfp.attachment.common.security.CurrentUser;
import com.wfp.attachment.common.security.CurrentUserProvider;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-ATTACHMENT-004. An ID is valid if the attachment is visible ({@code UPLOADED} or {@code LINKED}) and belongs to
 * the given seller. Validating does not link (BR-3); it records {@code last_validated_at}, which gives an unlinked
 * attachment the longer cleanup period (BR-2).
 */
@Service
@RequiredArgsConstructor
public class AttachmentValidationService {

    private final CurrentUserProvider currentUser;
    private final AttachmentRepository attachments;
    private final Clock clock;

    /** One result per distinct ID, in the order of the first mention (BR-4). */
    @Transactional
    public List<AttachmentValidationResult> validate(UUID sellerId, List<UUID> attachmentIds) {
        CurrentUser user = currentUser.require();
        Set<UUID> ids = new LinkedHashSet<>(attachmentIds);
        Set<UUID> valid = new HashSet<>(attachments.recordValidation(sellerId, ids, clock.instant(), user.userId()));
        return ids.stream().map(id -> new AttachmentValidationResult(id, valid.contains(id))).toList();
    }
}
