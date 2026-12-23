package com.wfp.warehouse.location.dto;

import com.wfp.warehouse.location.Location;
import com.wfp.warehouse.location.LocationType;
import java.util.UUID;

/** Payload of the {@code warehouse.Location*.v1} events (architecture/services/events.md). */
public record LocationSnapshot(UUID locationId, UUID warehouseId, String code, LocationType type, boolean active,
                               long version, String occurredAt) {

    public static LocationSnapshot of(Location l, String occurredAt) {
        return new LocationSnapshot(l.getId(), l.getWarehouseId(), l.getCode(), l.getType(), l.isActive(),
                l.getVersion(), occurredAt);
    }
}
