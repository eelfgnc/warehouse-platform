package com.wfp.warehouse.warehouse;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The Warehouse aggregate (architecture/database/warehouse-service.md, 4.1). The rules are checked by {@link WarehouseService}. */
@Entity
@Table(name = "warehouse")
public class Warehouse {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Embedded
    private Address address;

    @Column(name = "time_zone", nullable = false)
    private String timeZone;

    /** Warehouse-local. LOCAL_TIME: the default mapping would convert it with hibernate.jdbc.time_zone. */
    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "day_start_time", nullable = false)
    private LocalTime dayStartTime;

    @Column(name = "default_for_inbound", nullable = false)
    private boolean defaultForInbound;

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

    protected Warehouse() {
    }

    Warehouse(UUID id, String code, String name, Address address, String timeZone, LocalTime dayStartTime,
              boolean defaultForInbound, UUID userId, Instant now) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.address = address;
        this.timeZone = timeZone;
        this.dayStartTime = dayStartTime;
        this.defaultForInbound = defaultForInbound;
        this.active = true;
        this.createdAt = now;
        this.createdBy = userId;
        touch(userId, now);
    }

    void update(String name, Address address, String timeZone, LocalTime dayStartTime, UUID userId, Instant now) {
        this.name = name;
        this.address = address;
        this.timeZone = timeZone;
        this.dayStartTime = dayStartTime;
        touch(userId, now);
    }

    void setDefaultForInbound(boolean value, UUID userId, Instant now) {
        defaultForInbound = value;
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
    public String getCode() { return code; }
    public String getName() { return name; }
    public Address getAddress() { return address; }
    public String getTimeZone() { return timeZone; }
    public LocalTime getDayStartTime() { return dayStartTime; }
    public boolean isDefaultForInbound() { return defaultForInbound; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version == null ? 0L : version; }
}
