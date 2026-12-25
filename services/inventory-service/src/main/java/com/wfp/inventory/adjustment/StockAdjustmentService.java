package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.StockAdjustmentRepository.Item;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Location;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Product;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Unit;
import com.wfp.inventory.adjustment.dto.CreateStockAdjustmentRequest;
import com.wfp.inventory.adjustment.dto.RequestedReason;
import com.wfp.inventory.adjustment.dto.StockAdjustmentDetailResponse;
import com.wfp.inventory.attachment.AttachmentClient;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.quarantine.DamagedGoods;
import com.wfp.inventory.quarantine.DamagedLotService;
import com.wfp.inventory.quarantine.RejectionReason;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-008 and UC-INVENTORY-009: a manager corrects sellable stock at a location, or moves damaged goods into a
 * quarantine lot. Reserved stock is never touched and available never becomes negative. Locks: the product's stock row,
 * then the stock item, then the units by ID; the lot of a {@code DAMAGED} adjustment and the threshold come after them.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentService {

    private final StockAdjustmentRepository adjustments;
    private final StockAdjustmentQueryRepository queries;
    private final StockRepository stock;
    private final StockAdjustmentEvents events;
    private final DamagedLotService damagedLots;
    private final AttachmentClient attachments;
    private final Clock clock;

    /** What the request names, checked against the read models; nothing of it needs a lock. */
    private record Checked(Product product, AdjustmentReason reason, int delta, Location location) {
    }

    /**
     * UC-INVENTORY-009 step 2: the damage photos, asked of attachment-service before the transaction, so that no lock
     * waits for it. The request is checked first, so a wrong one does not depend on attachment-service.
     */
    public void checkAttachments(CurrentUser user, CreateStockAdjustmentRequest request) {
        List<UUID> ids = request.attachmentIds();
        if (request.reasonCode() != RequestedReason.DAMAGED || ids == null) {
            return;
        }
        Checked checked = check(user, request);
        Set<UUID> invalid = attachments.invalidIds(checked.product().sellerId(), new LinkedHashSet<>(ids));
        if (!invalid.isEmpty()) {
            String message = "The photo does not exist.";
            List<FieldViolation> errors = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                if (invalid.contains(ids.get(i))) {
                    errors.add(new FieldViolation("attachmentIds[" + i + "]", "INVALID_ATTACHMENT", message));
                }
            }
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_ATTACHMENT", message, errors);
        }
    }

    /** The photos must have passed {@link #checkAttachments}. */
    @Transactional
    public StockAdjustmentDetailResponse create(CurrentUser user, CreateStockAdjustmentRequest request) {
        Checked checked = check(user, request);
        Product product = checked.product();
        AdjustmentReason reason = checked.reason();
        Location location = checked.location();
        int delta = checked.delta();
        boolean serialized = product.trackingMode() == TrackingMode.SERIALIZED;

        stock.lockProducts(List.of(request.productId()), product.sellerId());
        Item item = adjustments.lockItem(request.locationId(), request.productId()).orElse(null);
        List<Unit> units = serialized ? units(reason, request, location) : List.of();
        requireUnreserved(item, delta);
        if (item == null) {
            item = adjustments.createItem(product.sellerId(), request.productId(), product.trackingMode(),
                    location.warehouseId(), request.locationId(), user.userId());
        }

        var damage = reason == AdjustmentReason.DAMAGED
                ? new NewAdjustment.Damage(request.damageReasonCode(), Ids.newId(), request.quarantineLocationId(),
                        request.attachmentIds() == null ? List.of() : request.attachmentIds())
                : null;
        var adjustment = new NewAdjustment(Ids.newId(), product.sellerId(), request.productId(), product.sku(),
                product.trackingMode(), location.warehouseId(), request.locationId(), item.id(), delta, reason,
                request.note(), request.sellerNote(), user.userId(), now(),
                units.stream().map(u -> new NewAdjustment.Unit(u.id(), u.barcode(), u.manufacturerSerial())).toList(),
                damage);
        adjustments.changeCounters(adjustment);
        // the lot first: the adjustment and the units point at it
        String lotNumber = damage == null ? null : damagedLots.open(damagedGoods(adjustment));
        adjustments.insert(adjustment);
        if (serialized) {
            boolean found = reason == AdjustmentReason.FOUND;
            UnitStatus to = switch (reason) {
                case FOUND -> UnitStatus.AVAILABLE;
                case DAMAGED -> UnitStatus.QUARANTINED;
                default -> UnitStatus.LOST;
            };
            adjustments.changeUnits(adjustment, found ? UnitStatus.LOST : UnitStatus.AVAILABLE, to);
        }
        events.adjusted(adjustment, lotNumber);
        return queries.find(user.warehouseScope(), adjustment.id()).orElseThrow();
    }

    private Checked check(CurrentUser user, CreateStockAdjustmentRequest request) {
        Product product = adjustments.product(request.productId())
                .orElseThrow(() -> ApiException.notFound("Product not found."));
        var reason = AdjustmentReason.valueOf(request.reasonCode().name());
        boolean serialized = product.trackingMode() == TrackingMode.SERIALIZED;
        if (serialized && reason == AdjustmentReason.COUNT_CORRECTION) {
            throw ApiException.unprocessable("COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED",
                    "A serialized product is corrected with LOST or FOUND and unit barcodes.");
        }
        List<FieldViolation> errors = new ArrayList<>();
        int delta = serialized ? deltaOfUnits(reason, request, errors) : deltaOfQuantity(reason, request, errors);
        checkDamageFields(reason, request, errors);
        requireNone(errors);
        if (reason == AdjustmentReason.DAMAGED) {
            if (request.damageReasonCode() == null) {
                throw ApiException.unprocessable("DAMAGE_REASON_REQUIRED",
                        "A damaged adjustment needs a damage reason.");
            }
            if (request.damageReasonCode() == RejectionReason.OTHER && request.sellerNote() == null) {
                throw ApiException.unprocessable("REJECTION_NOTE_REQUIRED",
                        "Tell the seller in sellerNote what is wrong with the goods.");
            }
        }
        // E4: every way a location cannot be used is the same answer, so nothing about other warehouses leaks
        Location location = adjustments.location(request.locationId())
                .filter(l -> l.active() && l.type() == LocationType.STORAGE
                        && user.warehouseScope().canAccess(l.warehouseId()))
                .orElseThrow(() -> ApiException.unprocessable("INVALID_LOCATION",
                        "The location must be an active storage location of one of your warehouses."));
        if (reason == AdjustmentReason.DAMAGED) {
            requireQuarantineLocation(request.quarantineLocationId(), location.warehouseId());
        }
        return new Checked(product, reason, delta, location);
    }

    /** TL-35: a damaged lot never stays in a storage location. */
    private void requireQuarantineLocation(UUID id, UUID warehouseId) {
        boolean usable = id != null && adjustments.location(id)
                .filter(l -> l.active() && l.type() == LocationType.QUARANTINE
                        && l.warehouseId().equals(warehouseId))
                .isPresent();
        if (!usable) {
            throw ApiException.unprocessable("QUARANTINE_LOCATION_REQUIRED",
                    "Name an active quarantine location of the same warehouse.");
        }
    }

    private static DamagedGoods damagedGoods(NewAdjustment a) {
        var damage = a.damage();
        return new DamagedGoods(damage.quarantineLotId(), a.id(), a.sellerId(), a.productId(), a.sku(),
                a.trackingMode(), a.warehouseId(), damage.quarantineLocationId(), -a.quantityDelta(), damage.reason(),
                a.sellerNote(), damage.attachmentIds(),
                a.units().stream().map(u -> new DamagedGoods.Unit(u.id(), u.barcode(), u.manufacturerSerial()))
                        .toList(),
                a.adjustedBy(), a.adjustedAt());
    }

    /** Taken under the lock, so that the order of the history is the order of the changes. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /** E6 and E7: a decrease takes only what is on hand, and of that only what no order is promised. */
    private static void requireUnreserved(Item item, int delta) {
        if (delta > 0) {
            return;
        }
        int onHand = item == null ? 0 : item.onHand();
        int reserved = item == null ? 0 : item.reserved();
        if (-delta > onHand) {
            throw ApiException.unprocessable("NEGATIVE_STOCK_NOT_ALLOWED",
                    "The location does not hold that many of the product.");
        }
        if (-delta > onHand - reserved) {
            throw reservedStock();
        }
    }

    private static ApiException reservedStock() {
        return ApiException.unprocessable("RESERVED_STOCK_PROTECTED",
                "The stock is reserved for orders and cannot be taken by an adjustment.");
    }

    private static int deltaOfQuantity(AdjustmentReason reason, CreateStockAdjustmentRequest request,
                                       List<FieldViolation> errors) {
        Integer delta = request.quantityDelta();
        boolean decrease = reason == AdjustmentReason.LOST || reason == AdjustmentReason.DAMAGED;
        if (delta == null) {
            errors.add(new FieldViolation("quantityDelta", "REQUIRED", "is required for this product"));
        } else if (delta == 0 || decrease && delta > 0 || reason == AdjustmentReason.FOUND && delta < 0) {
            errors.add(new FieldViolation("quantityDelta", "INVALID",
                    "must not be 0, is negative for LOST and DAMAGED and positive for FOUND"));
        }
        if (request.unitBarcodes() != null) {
            errors.add(new FieldViolation("unitBarcodes", "NOT_ALLOWED", "is for serialized products only"));
        }
        return delta == null ? 0 : delta;
    }

    private static int deltaOfUnits(AdjustmentReason reason, CreateStockAdjustmentRequest request,
                                    List<FieldViolation> errors) {
        List<String> barcodes = request.unitBarcodes();
        if (request.quantityDelta() != null) {
            errors.add(new FieldViolation("quantityDelta", "NOT_ALLOWED", "is not allowed for serialized products"));
        }
        if (barcodes == null || barcodes.isEmpty()) {
            errors.add(new FieldViolation("unitBarcodes", "REQUIRED", "is required for serialized products"));
            return 0;
        }
        if (new HashSet<>(barcodes).size() != barcodes.size()) {
            errors.add(new FieldViolation("unitBarcodes", "DUPLICATE", "must name each barcode once"));
        }
        return reason == AdjustmentReason.FOUND ? barcodes.size() : -barcodes.size();
    }

    private static void checkDamageFields(AdjustmentReason reason, CreateStockAdjustmentRequest request,
                                          List<FieldViolation> errors) {
        List<UUID> photos = request.attachmentIds();
        if (reason == AdjustmentReason.DAMAGED) {
            if (photos != null && new HashSet<>(photos).size() != photos.size()) {
                errors.add(new FieldViolation("attachmentIds", "DUPLICATE", "must name each photo once"));
            }
            return;
        }
        notAllowed(errors, "damageReasonCode", request.damageReasonCode());
        notAllowed(errors, "attachmentIds", photos);
        notAllowed(errors, "quarantineLocationId", request.quarantineLocationId());
    }

    private static void notAllowed(List<FieldViolation> errors, String field, Object value) {
        if (value != null) {
            errors.add(new FieldViolation(field, "NOT_ALLOWED", "is for DAMAGED only"));
        }
    }

    private static void requireNone(List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    errors);
        }
    }

    /**
     * Locks the units and checks every one: {@code LOST} and {@code DAMAGED} take {@code AVAILABLE} units of this
     * location, {@code FOUND} takes {@code LOST} units of this warehouse (PO-7). An unknown barcode is reported before a reserved unit.
     */
    private List<Unit> units(AdjustmentReason reason, CreateStockAdjustmentRequest request, Location location) {
        List<String> barcodes = request.unitBarcodes();
        List<Unit> locked = adjustments.lockUnits(request.productId(), barcodes);
        Map<String, Unit> byBarcode = locked.stream().collect(Collectors.toMap(Unit::barcode, Function.identity()));
        boolean found = reason == AdjustmentReason.FOUND;

        List<FieldViolation> unknown = new ArrayList<>();
        boolean reserved = false;
        boolean elsewhere = false;
        for (int i = 0; i < barcodes.size(); i++) {
            Unit unit = byBarcode.get(barcodes.get(i));
            boolean here = unit != null && (found || request.locationId().equals(unit.locationId()));
            if (here && !found && unit.status() == UnitStatus.RESERVED) {
                reserved = true;
            } else if (!here || unit.status() != (found ? UnitStatus.LOST : UnitStatus.AVAILABLE)) {
                unknown.add(new FieldViolation("unitBarcodes[" + i + "]", "UNKNOWN_UNIT_BARCODE",
                        found ? "is not a lost unit of this product"
                                : "is not an available unit of this product at the location"));
            } else if (found && !unit.warehouseId().equals(location.warehouseId())) {
                elsewhere = true;
            }
        }
        if (!unknown.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNKNOWN_UNIT_BARCODE",
                    "Not every barcode names a unit that can be adjusted here.", unknown);
        }
        if (reserved) {
            throw reservedStock();
        }
        if (elsewhere) {
            throw ApiException.unprocessable("UNIT_WAREHOUSE_MISMATCH",
                    "A lost unit can only be found in the warehouse where it was written off.");
        }
        return locked;
    }
}
