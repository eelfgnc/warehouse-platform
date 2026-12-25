package com.wfp.warehouse.warehouse;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.outbox.OutboundEvent;
import com.wfp.warehouse.common.outbox.OutboxPublisher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.common.util.Timestamps;
import com.wfp.warehouse.staff.CallerWarehouseScope;
import com.wfp.warehouse.warehouse.dto.CreateWarehouseRequest;
import com.wfp.warehouse.warehouse.dto.UpdateWarehouseRequest;
import com.wfp.warehouse.warehouse.dto.WarehouseBackfillItem;
import com.wfp.warehouse.warehouse.dto.WarehouseResponse;
import com.wfp.warehouse.warehouse.dto.WarehouseSnapshot;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** UC-WAREHOUSE-001 to 005. The controller lets only admins call the write operations. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WarehouseService {

    static final String TOPIC = "warehouse.warehouse.events";
    private static final LocalTime DEFAULT_DAY_START = LocalTime.of(6, 0);

    private final WarehouseRepository warehouses;
    private final CallerWarehouseScope callerScope;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;
    private final ApplicationEventPublisher applicationEvents;
    private final Clock clock;

    /** UC-WAREHOUSE-001. The first warehouse becomes the default for inbound. */
    @Transactional
    public WarehouseResponse create(CurrentUser user, CreateWarehouseRequest request) {
        return create(user, Ids.newId(), request);
    }

    /** With a given ID, for the sample data of local development. */
    @Transactional
    public WarehouseResponse create(CurrentUser user, UUID id, CreateWarehouseRequest request) {
        warehouses.lockDefaultForInbound(); // also makes the code check race-free
        if (warehouses.existsByCode(request.code())) {
            throw ApiException.conflict("DUPLICATE_WAREHOUSE_CODE",
                    "A warehouse with code " + request.code() + " already exists.");
        }
        boolean first = warehouses.findDefaultForUpdate().isEmpty();
        var now = now();
        LocalTime dayStart = request.dayStartTime() == null ? DEFAULT_DAY_START : LocalTime.parse(request.dayStartTime());
        var warehouse = warehouses.saveAndFlush(new Warehouse(id, request.code(), request.name(),
                request.address(), request.timeZone(), dayStart, first, user.userId(), now));

        publish("warehouse.WarehouseCreated.v1", warehouse, now);
        Map<String, Object> details = codeAndName(warehouse);
        details.put("defaultForInbound", first);
        record("WAREHOUSE_CREATED", warehouse, details);
        return WarehouseResponse.from(warehouse);
    }

    /** UC-WAREHOUSE-002: active and inactive warehouses of the caller's scope. */
    @Transactional(readOnly = true)
    public Page<WarehouseResponse> list(CurrentUser user, int page, int size, Sort sort) {
        WarehouseScope scope = callerScope.of(user);
        var request = PageRequest.of(page, size, sort);
        var found = scope.isUnrestricted()
                ? warehouses.findAll(request) : warehouses.findByIdIn(scope.warehouseIds(), request);
        return found.map(WarehouseResponse::from);
    }

    /** UC-WAREHOUSE-002: a warehouse outside the caller's scope is {@code 404}, never {@code 403}. */
    @Transactional(readOnly = true)
    public WarehouseResponse get(CurrentUser user, UUID id) {
        if (!callerScope.of(user).canAccess(id)) {
            throw notFound(id);
        }
        return WarehouseResponse.from(warehouses.findById(id).orElseThrow(() -> notFound(id)));
    }

    /** UC-WAREHOUSE-003. A request that changes nothing writes nothing (TL-7). */
    @Transactional
    public WarehouseResponse update(CurrentUser user, UUID id, UpdateWarehouseRequest request) {
        Warehouse warehouse = lock(id, request.version());
        LocalTime dayStart = LocalTime.parse(request.dayStartTime());
        Map<String, Object> changes = new LinkedHashMap<>();
        addChange(changes, "name", warehouse.getName(), request.name());
        addChange(changes, "address", warehouse.getAddress(), request.address());
        addChange(changes, "timeZone", warehouse.getTimeZone(), request.timeZone());
        addChange(changes, "dayStartTime", warehouse.getDayStartTime().toString(), dayStart.toString());
        if (changes.isEmpty()) {
            return WarehouseResponse.from(warehouse);
        }
        var now = now();
        warehouse.update(request.name(), request.address(), request.timeZone(), dayStart, user.userId(), now);
        warehouses.saveAndFlush(warehouse);
        publish("warehouse.WarehouseUpdated.v1", warehouse, now);
        record("WAREHOUSE_UPDATED", warehouse, changes);
        return WarehouseResponse.from(warehouse);
    }

    /** UC-WAREHOUSE-004. */
    @Transactional
    public WarehouseResponse deactivate(CurrentUser user, UUID id, Long expectedVersion) {
        Warehouse warehouse = lock(id, expectedVersion);
        if (!warehouse.isActive()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The warehouse is already inactive.");
        }
        if (warehouse.isDefaultForInbound()) {
            throw ApiException.unprocessable("DEFAULT_WAREHOUSE_REQUIRED",
                    "Make another warehouse the default for inbound first.");
        }
        var now = now();
        warehouse.deactivate(user.userId(), now);
        warehouses.saveAndFlush(warehouse);
        publish("warehouse.WarehouseDeactivated.v1", warehouse, now);
        record("WAREHOUSE_DEACTIVATED", warehouse, codeAndName(warehouse));
        return WarehouseResponse.from(warehouse);
    }

    /** UC-WAREHOUSE-004. The unassigned tasks are retried after the commit (step 3). */
    @Transactional
    public WarehouseResponse reactivate(CurrentUser user, UUID id, Long expectedVersion) {
        Warehouse warehouse = lock(id, expectedVersion);
        if (warehouse.isActive()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The warehouse is already active.");
        }
        var now = now();
        warehouse.reactivate(user.userId(), now);
        warehouses.saveAndFlush(warehouse);
        publish("warehouse.WarehouseUpdated.v1", warehouse, now);
        record("WAREHOUSE_REACTIVATED", warehouse, codeAndName(warehouse));
        applicationEvents.publishEvent(new WarehouseReactivated(id));
        return WarehouseResponse.from(warehouse);
    }

    /** UC-WAREHOUSE-005. For the current default nothing is written (TL-15). */
    @Transactional
    public WarehouseResponse makeDefaultForInbound(CurrentUser user, UUID id, Long expectedVersion) {
        warehouses.lockDefaultForInbound();
        Warehouse target = lock(id, expectedVersion);
        if (target.isDefaultForInbound()) {
            return WarehouseResponse.from(target);
        }
        if (!target.isActive()) {
            throw ApiException.unprocessable("WAREHOUSE_INACTIVE", "An inactive warehouse cannot be the default.");
        }
        var now = now();
        Warehouse previous = warehouses.findDefaultForUpdate()
                .orElseThrow(() -> new IllegalStateException("No default warehouse although warehouses exist"));
        previous.setDefaultForInbound(false, user.userId(), now);
        warehouses.saveAndFlush(previous); // first: the unique index allows one default at any moment
        target.setDefaultForInbound(true, user.userId(), now);
        warehouses.saveAndFlush(target);

        publish("warehouse.WarehouseUpdated.v1", previous, now);
        publish("warehouse.WarehouseUpdated.v1", target, now);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("previousWarehouseId", previous.getId().toString());
        details.put("newWarehouseId", target.getId().toString());
        record("DEFAULT_INBOUND_WAREHOUSE_CHANGED", target, details);
        return WarehouseResponse.from(target);
    }

    /** UC-WAREHOUSE-029: active and inactive, no staff scope. {@code updatedFrom} may be null. */
    @Transactional(readOnly = true)
    public Page<WarehouseBackfillItem> snapshots(Instant updatedFrom, Pageable page) {
        var found = updatedFrom == null
                ? warehouses.findAll(page) : warehouses.findByUpdatedAtGreaterThanEqual(updatedFrom, page);
        return found.map(WarehouseBackfillItem::from);
    }

    /** UC-WAREHOUSE-028: the warehouses the start-of-day job looks at. */
    @Transactional(readOnly = true)
    public List<StartOfDayWarehouse> activeForStartOfDay() {
        return warehouses.findByActiveTrueOrderById().stream()
                .map(w -> new StartOfDayWarehouse(w.getId(), w.getTimeZone(), w.getDayStartTime()))
                .toList();
    }

    /**
     * For things created in or reactivated with a warehouse: unknown or outside the scope is {@code 404} (TL-15),
     * inactive is {@code 422 WAREHOUSE_INACTIVE}. It stays active until the end of the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireActive(WarehouseScope scope, UUID id) {
        Warehouse warehouse = warehouses.findForShare(id).filter(w -> scope.canAccess(id))
                .orElseThrow(() -> notFound(id));
        if (!warehouse.isActive()) {
            throw ApiException.unprocessable("WAREHOUSE_INACTIVE", "The warehouse is inactive.");
        }
    }

    /**
     * For events about a warehouse, which are handled for inactive ones too: it cannot be deactivated or
     * reactivated until the end of the caller's transaction.
     *
     * @throws java.util.NoSuchElementException if there is no such warehouse
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TaskWarehouse lockForTasks(UUID id) {
        Warehouse warehouse = warehouses.findForShare(id).orElseThrow();
        return new TaskWarehouse(warehouse.isActive(), warehouse.getTimeZone());
    }

    /** Loads the warehouse with a row lock and compares the version first (TL-6: a mismatch is always this error). */
    private Warehouse lock(UUID id, Long expectedVersion) {
        Warehouse warehouse = warehouses.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (expectedVersion != null && warehouse.getVersion() != expectedVersion) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The warehouse was changed in the meantime. Reload it and try again.");
        }
        return warehouse;
    }

    private void publish(String type, Warehouse warehouse, Instant now) {
        String id = warehouse.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, null,
                WarehouseSnapshot.of(warehouse, Timestamps.format(now))));
    }

    private void record(String action, Warehouse warehouse, Map<String, Object> details) {
        audit.record(action, "WAREHOUSE", warehouse.getId(), null, warehouse.getId(), details);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static Map<String, Object> codeAndName(Warehouse warehouse) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("code", warehouse.getCode());
        details.put("name", warehouse.getName());
        return details;
    }

    private static void addChange(Map<String, Object> changes, String field, Object oldValue, Object newValue) {
        if (!Objects.equals(oldValue, newValue)) {
            changes.put(field, Map.of("old", oldValue, "new", newValue));
        }
    }

    private static ApiException notFound(UUID id) {
        return ApiException.notFound("Warehouse " + id + " was not found.");
    }
}
