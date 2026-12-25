package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.quarantine.dto.DecideQuarantineLotRequest;
import com.wfp.inventory.quarantine.dto.QuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.ReturnRecipient;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-006: the seller decides, once, what happens to a lot. Only the lot changes: counters and units stay as
 * they are until the goods are disposed or picked. The lot row is locked, so of two decisions at the same moment the
 * second one sees the first.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineDecisionService {

    private final QuarantineLotRepository lots;
    private final QuarantineLotQueryRepository queries;
    private final QuarantineEvents events;
    private final Clock clock;

    @Transactional
    public QuarantineLotDetailResponse decide(CurrentUser user, UUID lotId, DecideQuarantineLotRequest request) {
        UUID sellerId = user.requireSellerId();
        var lot = lots.lockOwn(sellerId, lotId)
                .orElseThrow(() -> ApiException.notFound("Quarantine lot not found."));
        if (lot.status() != LotStatus.AWAITING_DECISION) {
            throw ApiException.conflict("QUARANTINE_DECISION_ALREADY_MADE",
                    "A decision was already made for this lot; it cannot be changed.");
        }
        if (lot.version() != request.version()) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The lot was modified by someone else. Reload it and try again.");
        }
        ReturnRecipient recipient = recipient(request);
        var decision = new Decision(request.decision(), recipient, user.userId(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
        lots.decide(lotId, decision);
        events.decided(lot, decision);
        return queries.find(sellerId, lotId).orElseThrow();
    }

    /** The recipient of a return, complete; {@code null} for a disposal. */
    private static ReturnRecipient recipient(DecideQuarantineLotRequest request) {
        var given = request.returnRecipient();
        if (request.decision() == LotDecision.DISPOSE) {
            if (given != null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED",
                        "The request is invalid.", List.of(new FieldViolation("returnRecipient", "NOT_ALLOWED",
                        "must not be sent with DISPOSE")));
            }
            return null;
        }
        List<FieldViolation> missing = missing(given);
        if (!missing.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "RETURN_RECIPIENT_REQUIRED",
                    "A return needs the recipient's name, phone, e-mail and address.", missing);
        }
        var address = given.address();
        return new ReturnRecipient(given.name(), given.phone(), given.email(),
                new ReturnRecipient.Address(address.line1(), address.line2(), address.city(), address.postalCode(),
                        address.region(), address.country()));
    }

    private static List<FieldViolation> missing(DecideQuarantineLotRequest.Recipient recipient) {
        List<FieldViolation> missing = new ArrayList<>();
        if (recipient == null) {
            require(missing, "returnRecipient", null);
            return missing;
        }
        require(missing, "returnRecipient.name", recipient.name());
        require(missing, "returnRecipient.phone", recipient.phone());
        require(missing, "returnRecipient.email", recipient.email());
        var address = recipient.address();
        if (address == null) {
            require(missing, "returnRecipient.address", null);
            return missing;
        }
        require(missing, "returnRecipient.address.line1", address.line1());
        require(missing, "returnRecipient.address.city", address.city());
        require(missing, "returnRecipient.address.postalCode", address.postalCode());
        require(missing, "returnRecipient.address.country", address.country());
        return missing;
    }

    private static void require(List<FieldViolation> missing, String field, Object value) {
        if (value == null) {
            missing.add(new FieldViolation(field, "REQUIRED", "is required"));
        }
    }
}
