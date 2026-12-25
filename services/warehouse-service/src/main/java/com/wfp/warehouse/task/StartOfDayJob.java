package com.wfp.warehouse.task;

import com.wfp.warehouse.warehouse.StartOfDayWarehouse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.BooleanSupplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * UC-WAREHOUSE-028: once per active warehouse and local date, from its start-of-day time on, the not started tasks
 * of assignees who cannot do them (absent, inactive, no member any more) are moved and the unassigned tasks retried. Every instance ticks; {@code start_of_day_run}
 * decides which one runs. A warehouse that was missed (service down, reactivated, created) is run by the next tick
 * of the same local day.
 */
@Component
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StartOfDayJob {

    private final WarehouseService warehouses;
    private final StartOfDayRunRepository runs;
    private final TaskAssignmentService assignment;
    private final StartOfDayProperties properties;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${warehouse.start-of-day.tick}",
            initialDelayString = "${warehouse.start-of-day.initial-delay}",
            scheduler = StartOfDaySchedulerConfig.NAME)
    public void tick() {
        for (StartOfDayWarehouse warehouse : warehouses.activeForStartOfDay()) {
            try {
                runIfDue(warehouse);
            } catch (RuntimeException e) {
                log.error("Start of day of warehouse {} failed", warehouse.id(), e);
            }
        }
    }

    private void runIfDue(StartOfDayWarehouse warehouse) {
        // local date and time: a start time skipped by a clock change is passed, a repeated one finds the run
        var local = LocalDateTime.ofInstant(clock.instant(), ZoneId.of(warehouse.timeZone()));
        if (local.toLocalTime().isBefore(warehouse.dayStartTime())) {
            return;
        }
        LocalDate date = local.toLocalDate();
        var now = clock.instant();
        runs.claim(warehouse.id(), date, now, now.plus(properties.lease()))
                .ifPresent(attempt -> run(warehouse, date, attempt));
    }

    private void run(StartOfDayWarehouse warehouse, LocalDate date, int attempt) {
        var id = warehouse.id();
        BooleanSupplier held = () -> runs.renew(id, date, attempt, clock.instant().plus(properties.lease()));
        int reassigned = 0;
        int assigned = 0;
        try {
            var moved = assignment.reassignUnavailableIn(id, date, held);
            reassigned = moved.changed();
            var retried = assignment.retryUnassigned(id, AssignmentReason.START_OF_DAY, held);
            assigned = retried.changed();
            int failed = moved.failed() + retried.failed();
            if (failed == 0) {
                runs.complete(id, date, attempt, reassigned, assigned, clock.instant());
                log.info("Start of day of warehouse {} for {}: {} reassigned, {} assigned", id, date, reassigned,
                        assigned);
            } else {
                String first = moved.failed() > 0 ? moved.firstFailure() : retried.firstFailure();
                runs.fail(id, date, attempt, reassigned, assigned, failed + " task(s) failed, first " + first);
            }
        } catch (RuntimeException e) {
            log.error("Start of day of warehouse {} for {} failed", id, date, e);
            // the kind of the error only: a message may carry data
            runs.fail(id, date, attempt, reassigned, assigned, e.getClass().getSimpleName());
        }
    }
}
