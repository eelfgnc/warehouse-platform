package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.StockAdjustmentRepository.Item;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Location;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Product;
import com.wfp.inventory.adjustment.StockAdjustmentRepository.Unit;
import com.wfp.inventory.adjustment.dto.CreateStockAdjustmentRequest;
import com.wfp.inventory.adjustment.dto.StockAdjustmentDetailResponse;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-008: a manager corrects sellable stock at a location. Reserved stock is never touched and available
 * never becomes negative. Locks: the product's stock row, then the stock item, then the units by ID; the lot of a
 * later {@code DAMAGED} adjustment and the threshold come after them.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentService {

    private final StockAdjustmentRepository adjustments;
    private final StockAdjustmentQueryRepository queries;
    private final StockRepository stock;
    private final StockAdjustmentEvents events;
    private final Clock clock;

    @Transactional
    public StockAdjustmentDetailResponse create(CurrentUser user, CreateStockAdjustmentRequest request) {
        Product product = adjustments.product(request.productId())
                .orElseThrow(() -> ApiException.notFound("Product not found."));
        var reason = AdjustmentReason.valueOf(request.reasonCode().name());
        boolean serialized = product.trackingMode() == TrackingMode.SERIALIZED;
        if (serialized && reason == AdjustmentReason.COUNT_CORRECTION) {
            throw ApiException.unprocessable("COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED",
                    "A serialized product is corrected with LOST or FOUND and unit barcodes.");
        }
        int delta = serialized ? deltaOfUnits(reason, request) : deltaOfQuantity(reason, request);
        // E4: every way a location cannot be used is the same answer, so nothing about other warehouses leaks
        Location location = adjustments.location(request.locationId())
                .filter(l -> l.active() && l.type() == LocationType.STORAGE
                        && user.warehouseScope().canAccess(l.warehouseId()))
                .orElseThrow(() -> ApiException.unprocessable("INVALID_LOCATION",
                        "The location must be an active storage location of one of your warehouses."));

        stock.lockProducts(List.of(request.productId()), product.sellerId());
        Item item = adjustments.lockItem(request.locationId(), request.productId()).orElse(null);
        List<Unit> units = serialized ? units(reason, request, location) : List.of();
        requireUnreserved(item, delta);
        if (item == null) {
            item = adjustments.createItem(product.sellerId(), request.productId(), product.trackingMode(),
                    location.warehouseId(), request.locationId(), user.userId());
        }

        var adjustment = new NewAdjustment(Ids.newId(), product.sellerId(), request.productId(), product.sku(),
                product.trackingMode(), location.warehouseId(), request.locationId(), item.id(), delta, reason,
                request.note(), request.sellerNote(), user.userId(), now(),
                units.stream().map(u -> new NewAdjustment.Unit(u.id(), u.barcode(), u.manufacturerSerial())).toList());
        adjustments.changeCounters(adjustment);
        adjustments.insert(adjustment);
        if (serialized) {
            boolean found = reason == AdjustmentReason.FOUND;
            adjustments.changeUnits(adjustment, found ? UnitStatus.LOST : UnitStatus.AVAILABLE,
                    found ? UnitStatus.AVAILABLE : UnitStatus.LOST);
        }
        events.adjusted(adjustment);
        return queries.find(user.warehouseScope(), adjustment.id()).orElseThrow();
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

    private static int deltaOfQuantity(AdjustmentReason reason, CreateStockAdjustmentRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        Integer delta = request.quantityDelta();
        if (delta == null) {
            errors.add(new FieldViolation("quantityDelta", "REQUIRED", "is required for this product"));
        } else if (delta == 0 || reason == AdjustmentReason.LOST && delta > 0
                || reason == AdjustmentReason.FOUND && delta < 0) {
            errors.add(new FieldViolation("quantityDelta", "INVALID",
                    "must not be 0, is negative for LOST and positive for FOUND"));
        }
        if (request.unitBarcodes() != null) {
            errors.add(new FieldViolation("unitBarcodes", "NOT_ALLOWED", "is for serialized products only"));
        }
        requireNone(errors);
        return delta;
    }

    private static int deltaOfUnits(AdjustmentReason reason, CreateStockAdjustmentRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        List<String> barcodes = request.unitBarcodes();
        if (request.quantityDelta() != null) {
            errors.add(new FieldViolation("quantityDelta", "NOT_ALLOWED", "is not allowed for serialized products"));
        }
        if (barcodes == null || barcodes.isEmpty()) {
            errors.add(new FieldViolation("unitBarcodes", "REQUIRED", "is required for serialized products"));
        } else if (new HashSet<>(barcodes).size() != barcodes.size()) {
            errors.add(new FieldViolation("unitBarcodes", "DUPLICATE", "must name each barcode once"));
        }
        requireNone(errors);
        return reason == AdjustmentReason.FOUND ? barcodes.size() : -barcodes.size();
    }

    private static void requireNone(List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    errors);
        }
    }

    /**
     * Locks the units and checks every one: {@code LOST} takes {@code AVAILABLE} units of this location, {@code FOUND}
     * takes {@code LOST} units of this warehouse (PO-7). An unknown barcode is reported before a reserved unit.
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
