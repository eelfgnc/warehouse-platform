package com.wfp.warehouse.warehouse.dto;

import com.wfp.warehouse.warehouse.Address;
import com.wfp.warehouse.warehouse.Warehouse;
import java.util.UUID;

/** Payload of the {@code warehouse.Warehouse*.v1} events (architecture/services/events.md). */
public record WarehouseSnapshot(UUID warehouseId, String code, String name, Address address, String timeZone,
                                boolean defaultForInbound, boolean active, long version, String occurredAt) {

    public static WarehouseSnapshot of(Warehouse w, String occurredAt) {
        return new WarehouseSnapshot(w.getId(), w.getCode(), w.getName(), w.getAddress(), w.getTimeZone(),
                w.isDefaultForInbound(), w.isActive(), w.getVersion(), occurredAt);
    }
}
