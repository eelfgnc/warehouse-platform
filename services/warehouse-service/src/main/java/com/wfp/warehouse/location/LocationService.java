package com.wfp.warehouse.location;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.outbox.OutboundEvent;
import com.wfp.warehouse.common.outbox.OutboxPublisher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.common.util.Timestamps;
import com.wfp.warehouse.location.dto.CreateLocationRequest;
import com.wfp.warehouse.location.dto.LocationBackfillItem;
import com.wfp.warehouse.location.dto.LocationResponse;
import com.wfp.warehouse.location.dto.LocationSnapshot;
import com.wfp.warehouse.location.dto.UpdateLocationRequest;
import com.wfp.warehouse.staff.CallerWarehouseScope;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-WAREHOUSE-006 to 009. The controller lets only managers and admins call the write operations. */
@Service
public class LocationService {

    static final String TOPIC = "warehouse.location.events";

    private final LocationRepository locations;
    private final WarehouseService warehouses;
    private final CallerWarehouseScope callerScope;
    private final InventoryClient inventory;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;
    private final Clock clock;

    LocationService(LocationRepository locations, WarehouseService warehouses, CallerWarehouseScope callerScope,
                    InventoryClient inventory, OutboxPublisher outbox, AuditEventPublisher audit, Clock clock) {
        this.locations = locations;
        this.warehouses = warehouses;
        this.callerScope = callerScope;
        this.inventory = inventory;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /** UC-WAREHOUSE-006. */
    @Transactional
    public LocationResponse create(CurrentUser user, CreateLocationRequest request) {
        warehouses.requireActive(callerScope.of(user), request.warehouseId());
        if (locations.existsByWarehouseIdAndCode(request.warehouseId(), request.code())) {
            throw duplicateCode(request.code());
        }
        var now = now();
        var location = save(new Location(Ids.newId(), request.warehouseId(), request.code(), request.type(),
                user.userId(), now));
        publish("warehouse.LocationCreated.v1", location, now);
        record("LOCATION_CREATED", location, codeAndType(location));
        return LocationResponse.from(location);
    }

    /** UC-WAREHOUSE-007. All filters are optional and only narrow the caller's scope. */
    @Transactional(readOnly = true)
    public Page<LocationResponse> list(CurrentUser user, UUID warehouseId, Collection<LocationType> types, String q,
                                       Boolean active, int page, int size, Sort sort) {
        WarehouseScope scope = callerScope.of(user);
        if (scope.isNone() || (warehouseId != null && !scope.canAccess(warehouseId))) {
            return Page.empty(PageRequest.of(page, size));
        }
        Specification<Location> filter = Specification.unrestricted();
        if (warehouseId != null) {
            filter = filter.and((l, query, cb) -> cb.equal(l.get("warehouseId"), warehouseId));
        } else if (!scope.isUnrestricted()) {
            filter = filter.and((l, query, cb) -> l.get("warehouseId").in(scope.warehouseIds()));
        }
        if (types != null && !types.isEmpty()) {
            filter = filter.and((l, query, cb) -> l.get("type").in(types));
        }
        if (q != null && !q.isBlank()) {
            String prefix = q.strip().toUpperCase(Locale.ROOT).replaceAll("([\\\\%_])", "\\\\$1") + "%";
            filter = filter.and((l, query, cb) -> cb.like(l.get("code"), prefix, '\\'));
        }
        if (active != null) {
            filter = filter.and((l, query, cb) -> cb.equal(l.get("active"), active));
        }
        return locations.findAll(filter, PageRequest.of(page, size, sort)).map(LocationResponse::from);
    }

    /** UC-WAREHOUSE-007: a location outside the caller's scope is {@code 404}, never {@code 403}. */
    @Transactional(readOnly = true)
    public LocationResponse get(CurrentUser user, UUID id) {
        return LocationResponse.from(inScope(user, id, locations.findById(id).orElseThrow(() -> notFound(id))));
    }

    /** UC-WAREHOUSE-029: active and inactive, no staff scope. {@code updatedFrom} may be null. */
    @Transactional(readOnly = true)
    public Page<LocationBackfillItem> snapshots(Instant updatedFrom, Pageable page) {
        var found = updatedFrom == null
                ? locations.findAll(page) : locations.findByUpdatedAtGreaterThanEqual(updatedFrom, page);
        return found.map(LocationBackfillItem::from);
    }

    /** UC-WAREHOUSE-008. Only a type change asks inventory-service (TL-26); no change writes nothing (TL-7). */
    @Transactional
    public LocationResponse update(CurrentUser user, UUID id, UpdateLocationRequest request) {
        Location location = lock(user, id, request.version());
        boolean codeChanged = !location.getCode().equals(request.code());
        boolean typeChanged = location.getType() != request.type();
        if (!codeChanged && !typeChanged) {
            return LocationResponse.from(location);
        }
        if (codeChanged && locations.existsByWarehouseIdAndCode(location.getWarehouseId(), request.code())) {
            throw duplicateCode(request.code());
        }
        if (typeChanged) {
            requireEmpty(location);
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        if (codeChanged) {
            changes.put("code", Map.of("old", location.getCode(), "new", request.code()));
        }
        if (typeChanged) {
            changes.put("type", Map.of("old", location.getType(), "new", request.type()));
        }
        var now = now();
        location.update(request.code(), request.type(), user.userId(), now);
        save(location);
        publish("warehouse.LocationUpdated.v1", location, now);
        record("LOCATION_UPDATED", location, changes);
        return LocationResponse.from(location);
    }

    /** UC-WAREHOUSE-009, PO-5: a location that holds stock stays active. */
    @Transactional
    public LocationResponse deactivate(CurrentUser user, UUID id, Long expectedVersion) {
        Location location = lock(user, id, expectedVersion);
        if (!location.isActive()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The location is already inactive.");
        }
        requireEmpty(location);
        var now = now();
        location.deactivate(user.userId(), now);
        save(location);
        publish("warehouse.LocationDeactivated.v1", location, now);
        record("LOCATION_DEACTIVATED", location, codeAndType(location));
        return LocationResponse.from(location);
    }

    /** UC-WAREHOUSE-009. */
    @Transactional
    public LocationResponse reactivate(CurrentUser user, UUID id, Long expectedVersion) {
        Location location = lock(user, id, expectedVersion);
        if (location.isActive()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The location is already active.");
        }
        warehouses.requireActive(WarehouseScope.UNRESTRICTED, location.getWarehouseId()); // scope: see lock()
        var now = now();
        location.reactivate(user.userId(), now);
        save(location);
        publish("warehouse.LocationUpdated.v1", location, now);
        record("LOCATION_REACTIVATED", location, codeAndType(location));
        return LocationResponse.from(location);
    }

    /**
     * Loads the location with a row lock, then checks scope and version (TL-6: a mismatch is always this error).
     * The lock is also held during the occupancy call; its timeouts limit how long others wait for this one row.
     */
    private Location lock(CurrentUser user, UUID id, Long expectedVersion) {
        Location location = inScope(user, id, locations.findForUpdate(id).orElseThrow(() -> notFound(id)));
        if (expectedVersion != null && location.getVersion() != expectedVersion) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The location was changed in the meantime. Reload it and try again.");
        }
        return location;
    }

    private Location inScope(CurrentUser user, UUID id, Location location) {
        if (!callerScope.of(user).canAccess(location.getWarehouseId())) {
            throw notFound(id);
        }
        return location;
    }

    private void requireEmpty(Location location) {
        var stock = inventory.occupancy(location.getId());
        if (stock.occupied()) {
            throw ApiException.conflict("LOCATION_NOT_EMPTY",
                    "The location still holds stock (stock items: %d, serialized units: %d, quarantine lots: %d)."
                            .formatted(stock.stockItemCount(), stock.inventoryUnitCount(), stock.quarantineLotCount()));
        }
    }

    /** Flushes now: the unique constraint must decide before the events are written. */
    private Location save(Location location) {
        try {
            return locations.saveAndFlush(location);
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("uq_location_warehouse_code")) {
                throw duplicateCode(location.getCode());
            }
            throw e;
        }
    }

    private void publish(String type, Location location, Instant now) {
        String id = location.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, null,
                LocationSnapshot.of(location, Timestamps.format(now))));
    }

    private void record(String action, Location location, Map<String, Object> details) {
        audit.record(action, "LOCATION", location.getId(), null, location.getWarehouseId(), details);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static Map<String, Object> codeAndType(Location location) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("code", location.getCode());
        details.put("type", location.getType());
        return details;
    }

    private static ApiException duplicateCode(String code) {
        return ApiException.conflict("DUPLICATE_LOCATION_CODE",
                "A location with code " + code + " already exists in this warehouse.");
    }

    private static ApiException notFound(UUID id) {
        return ApiException.notFound("Location " + id + " was not found.");
    }
}
