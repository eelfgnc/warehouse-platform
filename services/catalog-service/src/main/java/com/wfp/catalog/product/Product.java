package com.wfp.catalog.product;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** The Product aggregate (architecture/database/catalog-service.md, 3.1). Columns for later issues are not mapped yet. */
@Entity
@Table(name = "product")
public class Product {

    @Id
    private UUID id;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(nullable = false)
    private String sku;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "weight_grams", nullable = false)
    private int weightGrams;

    @Column(name = "length_mm", nullable = false)
    private int lengthMm;

    @Column(name = "width_mm", nullable = false)
    private int widthMm;

    @Column(name = "height_mm", nullable = false)
    private int heightMm;

    @Enumerated(EnumType.STRING)
    @Column(name = "tracking_mode", nullable = false)
    private TrackingMode trackingMode;

    @Column(name = "tracking_mode_locked", nullable = false)
    private boolean trackingModeLocked;

    @Column(name = "tracking_mode_locked_at")
    private Instant trackingModeLockedAt;

    @Column(name = "tracking_mode_locked_by_shipment_id")
    private UUID trackingModeLockedByShipmentId;

    private String barcode;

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

    protected Product() {
    }

    /** A new, active, unlocked product (UC-CATALOG-001 BR-6). */
    public Product(UUID id, UUID sellerId, String sku, String name, String description, int weightGrams,
                   int lengthMm, int widthMm, int heightMm, TrackingMode trackingMode, String barcode,
                   UUID createdBy, Instant now) {
        this.id = id;
        this.sellerId = sellerId;
        this.sku = sku;
        this.name = name;
        this.description = description;
        this.weightGrams = weightGrams;
        this.lengthMm = lengthMm;
        this.widthMm = widthMm;
        this.heightMm = heightMm;
        this.trackingMode = trackingMode;
        this.barcode = barcode;
        this.trackingModeLocked = false;
        this.active = true;
        this.createdAt = now;
        this.createdBy = createdBy;
        this.updatedAt = now;
        this.updatedBy = createdBy;
    }

    /** Replaces the editable fields (UC-CATALOG-003). The rules are checked by {@link ProductService}. */
    void update(String sku, String name, String description, int weightGrams, int lengthMm, int widthMm, int heightMm,
                TrackingMode trackingMode, String barcode, UUID userId, Instant now) {
        this.sku = sku;
        this.name = name;
        this.description = description;
        this.weightGrams = weightGrams;
        this.lengthMm = lengthMm;
        this.widthMm = widthMm;
        this.heightMm = heightMm;
        this.trackingMode = trackingMode;
        this.barcode = barcode;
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

    /** One-way lock by the system (UC-CATALOG-005); {@code submittedMode} replaces a mode edited in the meantime. */
    void lockTrackingMode(TrackingMode submittedMode, UUID shipmentId, Instant now) {
        trackingMode = submittedMode;
        trackingModeLocked = true;
        trackingModeLockedAt = now;
        trackingModeLockedByShipmentId = shipmentId;
        touch(null, now);
    }

    private void touch(UUID userId, Instant now) {
        updatedAt = now;
        updatedBy = userId;
    }

    public UUID getId() { return id; }
    public UUID getSellerId() { return sellerId; }
    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public int getWeightGrams() { return weightGrams; }
    public int getLengthMm() { return lengthMm; }
    public int getWidthMm() { return widthMm; }
    public int getHeightMm() { return heightMm; }
    public TrackingMode getTrackingMode() { return trackingMode; }
    public boolean isTrackingModeLocked() { return trackingModeLocked; }
    public String getBarcode() { return barcode; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
    public long getVersion() { return version == null ? 0L : version; }
}
