package com.wfp.warehouse.task;

import com.wfp.warehouse.common.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens and closes tasks for domain events (UC-WAREHOUSE-022/023/024), for any source. Every method is idempotent
 * and runs in the transaction of the consumed event. The caller has locked the warehouse
 * ({@code WarehouseService.lockForTasks}) and then the source context, which serializes the events of one source.
 * Complete and cancel before creating: that keeps the lock order of the engine.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TaskLifecycleService {

    private final TaskRepository tasks;
    private final TaskAssignmentService assignment;
    private final TaskEvents events;
    private final Clock clock;

    /** One task per type and source: a second call does nothing. */
    public void create(TaskType type, SourceRef source, UUID eventId) {
        if (tasks.existsBySourceTypeAndSourceIdAndType(source.type(), source.id(), type)) {
            return;
        }
        var task = new Task(Ids.newId(), type, source, eventId, now());
        assignment.assignNew(task);
        events.created(task);
    }

    /**
     * Completes the task if it is open, started or not; does nothing if there is none. {@code completedBy} is the
     * actor of the result event: a user ID, {@code system:<service>} (stored as NULL) or null.
     *
     * @throws IllegalArgumentException if {@code completedBy} is neither a UUID nor a system actor
     */
    public void complete(SourceType sourceType, UUID sourceId, TaskType type, Instant completedAt,
                         String completedBy) {
        UUID userId = completedBy == null || completedBy.startsWith("system:") ? null : UUID.fromString(completedBy);
        tasks.findForUpdateBySource(sourceType, sourceId).stream()
                .filter(task -> task.getType() == type && task.getStatus().isOpen())
                .forEach(task -> {
                    task.complete(completedAt, userId, now());
                    tasks.saveAndFlush(task);
                    events.completed(task, completedBy);
                });
    }

    /** Cancels every open task of the source. {@code reason} may be null. */
    public void cancelOpen(SourceType sourceType, UUID sourceId, Instant cancelledAt, String reason) {
        tasks.findForUpdateBySource(sourceType, sourceId).stream()
                .filter(task -> task.getStatus().isOpen())
                .forEach(task -> {
                    task.cancel(cancelledAt, reason, now());
                    tasks.saveAndFlush(task);
                    events.cancelled(task);
                });
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
