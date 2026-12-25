package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.error.FieldViolation;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.staff.dto.AbsenceResponse;
import com.wfp.warehouse.staff.dto.CreateAbsenceRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-018 to 020. Recording and removing lock the member, so overlapping requests run one after the other
 * and the assignment engine, which locks its candidate, sees the absence or has committed before it. The tasks are
 * moved after the commit, by the listener of the published event (lock order of the engine).
 */
@Service
@Transactional
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AbsenceService {

    /** {@code toDate - fromDate} at most. */
    private static final long MAX_SPAN_DAYS = 366;

    private final AbsenceRepository absences;
    private final StaffRepository staff;
    private final CallerWarehouseScope callerScope;
    private final AuditEventPublisher audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    AbsenceResponse record(CurrentUser user, UUID staffMemberId, CreateAbsenceRequest request) {
        requireValidRange(request.fromDate(), request.toDate());
        StaffRecord member = lockInScope(user, staffMemberId);
        if (absences.overlaps(staffMemberId, request.fromDate(), request.toDate())) {
            throw ApiException.conflict("ABSENCE_OVERLAPS",
                    "The period overlaps another absence of the staff member.");
        }
        var absence = new AbsenceResponse(Ids.newId(), staffMemberId, request.fromDate(), request.toDate(),
                request.note(), clock.instant().truncatedTo(ChronoUnit.MILLIS));
        absences.insert(absence, user.userId());
        record("STAFF_ABSENCE_RECORDED", member, absence);
        events.publishEvent(new StaffAbsenceRecorded(staffMemberId));
        return absence;
    }

    /** An absence is past only if it has ended in every warehouse of the member (TL-24). */
    void remove(CurrentUser user, UUID staffMemberId, UUID absenceId) {
        StaffRecord member = lockInScope(user, staffMemberId);
        AbsenceResponse absence = absences.find(staffMemberId, absenceId)
                .orElseThrow(() -> ApiException.notFound("Absence " + absenceId + " was not found."));
        LocalDate earliestToday = absences.timeZonesOf(staffMemberId).stream()
                .map(zone -> LocalDate.now(clock.withZone(ZoneId.of(zone))))
                .min(LocalDate::compareTo)
                .orElseGet(() -> LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        if (absence.toDate().isBefore(earliestToday)) {
            throw invalid("absenceId", "PAST_ABSENCE", "a past absence cannot be removed");
        }
        absences.delete(absenceId);
        record("STAFF_ABSENCE_REMOVED", member, absence);
        events.publishEvent(new StaffAbsenceRemoved(member.warehouseIds()));
    }

    /** A worker sees their own absences, a manager those of the staff of their warehouses. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<AbsenceResponse> list(CurrentUser user, UUID staffMemberId, LocalDate from, LocalDate to, int page,
                               int size, Sort sort) {
        WarehouseScope scope = callerScope.of(user);
        boolean managing = user.isAdmin() || user.hasRole(Roles.WAREHOUSE_MANAGER);
        staff.findById(staffMemberId)
                .filter(member -> scope.isUnrestricted()
                        || member.warehouseIds().stream().anyMatch(scope::canAccess))
                .filter(member -> managing || user.userId().equals(member.keycloakUserId()))
                .orElseThrow(() -> notFound(staffMemberId));
        return absences.find(staffMemberId, from, to, PageRequest.of(page, size, sort));
    }

    private StaffRecord lockInScope(CurrentUser user, UUID staffMemberId) {
        WarehouseScope scope = callerScope.forWrite(user);
        if (!staff.lock(staffMemberId)) {
            throw notFound(staffMemberId);
        }
        return staff.findById(staffMemberId)
                .filter(member -> scope.isUnrestricted()
                        || member.warehouseIds().stream().anyMatch(scope::canAccess))
                .orElseThrow(() -> notFound(staffMemberId));
    }

    private static void requireValidRange(LocalDate from, LocalDate to) {
        requireYear("fromDate", from);
        requireYear("toDate", to);
        if (to.isBefore(from)) {
            throw invalid("toDate", "BEFORE_FROM_DATE", "must not be before fromDate");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_SPAN_DAYS) {
            throw invalid("toDate", "RANGE_TOO_LONG", "must be at most " + MAX_SPAN_DAYS + " days after fromDate");
        }
    }

    /** ISO dates of four digits; larger years do not fit the database. */
    private static void requireYear(String field, LocalDate date) {
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw invalid(field, "OUT_OF_RANGE", "must have a year from 0001 to 9999");
        }
    }

    private static ApiException invalid(String field, String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                List.of(new FieldViolation(field, code, message)));
    }

    private static ApiException notFound(UUID staffMemberId) {
        return ApiException.notFound("Staff member " + staffMemberId + " was not found.");
    }

    /** Dates only, never the note; {@code warehouseId} is set when the member belongs to exactly one warehouse. */
    private void record(String action, StaffRecord member, AbsenceResponse absence) {
        audit.record(action, "STAFF_MEMBER", member.id(), null,
                member.warehouseIds().size() == 1 ? member.warehouseIds().getFirst() : null,
                Map.of("fromDate", absence.fromDate().toString(), "toDate", absence.toDate().toString()));
    }
}
