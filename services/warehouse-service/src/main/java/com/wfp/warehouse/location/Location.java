package com.wfp.warehouse.location;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** One addressable place of a warehouse (architecture/database/warehouse-service.md, 4.2). Rules: {@link LocationService}. */
@Entity
@Table(name = "location")
public class Location {

    @Id
    private UUID id;

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(nullable = false)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LocationType type;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "deactivated_at")
    private Instant deactivatedAt;

    @Column(name = "deactivated_by")
    private UUID deactivatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    private Long version;

    protected Location() {
    }

    Location(UUID id, UUID warehouseId, String code, LocationType type, UUID userId, Instant now) {
        this.id = id;
        this.warehouseId = warehouseId;
        this.active = true;
        this.createdAt = now;
        this.createdBy = userId;
        update(code, type, userId, now);
    }

    void update(String code, LocationType type, UUID userId, Instant now) {
        this.code = code;
        this.type = type;
        touch(userId, now);
    }

    void deactivate(UUID userId, Instant now) {
        active = false;
        deactivatedAt = now;
        deactivatedBy = userId;
        touch(userId, now);
    }

    void reactivate(UUID userId, Instant now) {
        active = true;
        deactivatedAt = null;
        deactivatedBy = null;
        touch(userId, now);
    }

    private void touch(UUID userId, Instant now) {
        updatedAt = now;
        updatedBy = userId;
    }

    public UUID getId() { return id; }
    public UUID getWarehouseId() { return warehouseId; }
    public String getCode() { return code; }
    public LocationType getType() { return type; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version == null ? 0L : version; }
}
