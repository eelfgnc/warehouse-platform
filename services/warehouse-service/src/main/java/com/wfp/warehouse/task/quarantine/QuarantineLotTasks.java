package com.wfp.warehouse.task.quarantine;

import com.wfp.warehouse.common.inbox.IncomingEvent;
import com.wfp.warehouse.task.SourceProgress;
import com.wfp.warehouse.task.SourceRef;
import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskLifecycleService;
import com.wfp.warehouse.task.TaskType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-024. Decisions are final, so a disposal task is never cancelled. Replayed and out-of-order events are
 * handled as {@link SourceProgress} describes.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
class QuarantineLotTasks {

    /** Ordered: a later constant supersedes the earlier ones. */
    private enum Stage { DISPOSAL_DECIDED, DISPOSED }

    private final TaskLifecycleService tasks;
    private final SourceProgress progress;

    /** A return to the seller needs no task here: its return order brings picking and packing (A1). */
    void decided(IncomingEvent event, QuarantineLotEvents.Decided data) {
        if (data.decision() != QuarantineLotEvents.Decision.DISPOSE) {
            return;
        }
        SourceRef source = source(data);
        if (progress.apply(event, source, Stage.DISPOSAL_DECIDED, attributes(data), Optional.of(lines(data)))) {
            tasks.create(TaskType.DISPOSAL, source, event.id());
        }
    }

    void disposed(IncomingEvent event, QuarantineLotEvents.Disposed data) {
        SourceRef source = source(data);
        progress.apply(event, source, Stage.DISPOSED, attributes(data), Optional.of(lines(data)));
        progress.complete(source, TaskType.DISPOSAL, data.disposedAt(), data.disposedByUserId());
    }

    private static SourceRef source(QuarantineLotEvents.Lot data) {
        return new SourceRef(SourceType.QUARANTINE_LOT, data.lotId(), data.lotNumber(), data.sellerId(),
                data.warehouseId());
    }

    /** Only disposals have a context, so the decision is always {@code DISPOSE}. */
    private static Map<String, Object> attributes(QuarantineLotEvents.Lot data) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("decision", QuarantineLotEvents.Decision.DISPOSE.name());
        attributes.put("locationCode", data.locationCode());
        attributes.put("trackingMode", data.trackingMode().name());
        if (data.sourceShipmentNumber() != null) {
            attributes.put("sourceShipmentNumber", data.sourceShipmentNumber());
        }
        return attributes;
    }

    private static List<Map<String, Object>> lines(QuarantineLotEvents.Lot data) {
        return List.of(SourceProgress.line(data.productId(), data.sku(), data.quantity(), data.locationCode(),
                data.units() == null ? 0 : data.units().size()));
    }
}
