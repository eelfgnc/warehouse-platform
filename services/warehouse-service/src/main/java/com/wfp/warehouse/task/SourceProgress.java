package com.wfp.warehouse.task;

import com.wfp.warehouse.common.inbox.IncomingEvent;
import com.wfp.warehouse.common.inbox.NonRetryableEventException;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What every event consumer does with a source (UC-WAREHOUSE-022 to 024). The events of one source normally arrive in
 * order, but a dead-lettered one can be replayed later. The stored status of the source therefore only moves forward:
 * a late event still closes its own task, and no task is opened for work that the source has already passed.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SourceProgress {

    private final TaskLifecycleService tasks;
    private final SourceContextRepository context;
    private final WarehouseService warehouses;

    /**
     * Checks the event, locks the warehouse and then the context of the source, and writes the event into it.
     * {@code stage} is what the event says about the source; the constants of {@code S} are ordered, a later one
     * supersedes the earlier ones.
     *
     * @return whether the task that follows from this stage may still be opened, i.e. the source was not past it
     * @throws NonRetryableEventException if the event has no time or names an unknown warehouse
     */
    public <S extends Enum<S>> boolean apply(IncomingEvent event, SourceRef source, S stage,
                                             Map<String, Object> attributes,
                                             Optional<List<Map<String, Object>>> lines) {
        if (event.time() == null) {
            throw new NonRetryableEventException("Event " + event.id() + " has no time");
        }
        // first in the lock order; this service owns the warehouses and never deletes them
        try {
            warehouses.lockForTasks(source.warehouseId());
        } catch (NoSuchElementException e) {
            throw new NonRetryableEventException("Event " + event.id() + " names an unknown warehouse", e);
        }
        var stored = context.lock(source, event.time());
        S before = stored.status() == null ? null : Enum.valueOf(stage.getDeclaringClass(), stored.status());
        boolean notPast = before == null || before.compareTo(stage) <= 0;
        context.update(source, stored, (notPast ? stage : before).name(), event.time(), attributes, lines);
        return notPast;
    }

    /** {@link TaskLifecycleService#complete} for a result event: an actor that is no user ID dead-letters it. */
    public void complete(SourceRef source, TaskType type, Instant completedAt, String completedBy) {
        try {
            tasks.complete(source.type(), source.id(), type, completedAt, completedBy);
        } catch (IllegalArgumentException e) {
            throw new NonRetryableEventException("Invalid actor in an event of source " + source.id(), e);
        }
    }

    /** One line of a source summary, without {@code locationCode} and {@code unitCount}. */
    public static Map<String, Object> line(UUID productId, String sku, int quantity) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("productId", productId.toString());
        line.put("sku", sku);
        line.put("quantity", quantity);
        return line;
    }

    /** A line of goods taken from a location; {@code unitCount} is left out for goods without units. */
    public static Map<String, Object> line(UUID productId, String sku, int quantity, String locationCode,
                                           int unitCount) {
        Map<String, Object> line = line(productId, sku, quantity);
        line.put("locationCode", locationCode);
        if (unitCount > 0) {
            line.put("unitCount", unitCount);
        }
        return line;
    }
}
