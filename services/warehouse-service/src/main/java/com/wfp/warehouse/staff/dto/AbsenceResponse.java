package com.wfp.warehouse.staff.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** An absence period of a staff member; both dates are inclusive. */
public record AbsenceResponse(UUID id, UUID staffMemberId, LocalDate fromDate, LocalDate toDate, String note,
                              Instant createdAt) {

    /** The note is personal data: it must not reach a log through this object. */
    @Override
    public String toString() {
        return "AbsenceResponse[id=" + id + ", staffMemberId=" + staffMemberId + "]";
    }
}
