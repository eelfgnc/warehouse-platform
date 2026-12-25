package com.wfp.warehouse.staff.dto;

import com.wfp.warehouse.common.validation.NoNul;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import tools.jackson.databind.annotation.JsonDeserialize;

/** UC-WAREHOUSE-018. Both dates are inclusive; a blank note is no note. */
public record CreateAbsenceRequest(
        @NotNull @JsonDeserialize(using = IsoDateDeserializer.class) LocalDate fromDate,
        @NotNull @JsonDeserialize(using = IsoDateDeserializer.class) LocalDate toDate,
        @Size(max = 1000) @NoNul String note) {

    public CreateAbsenceRequest {
        note = note == null || note.isBlank() ? null : note.strip();
    }

    /** The note is personal data: it must not reach a log through this object. */
    @Override
    public String toString() {
        return "CreateAbsenceRequest[fromDate=" + fromDate + ", toDate=" + toDate + "]";
    }
}
