package com.wfp.inventory.move;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.move.dto.CreateStockMoveRequest;
import com.wfp.inventory.move.dto.StockMoveDetailResponse;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.stock.StockRowRepository;
import com.wfp.inventory.stock.StockRowRepository.Item;
import com.wfp.inventory.stock.StockRowRepository.Location;
import com.wfp.inventory.stock.StockRowRepository.Product;
import com.wfp.inventory.stock.StockRowRepository.Unit;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-021: staff move unreserved stock of one product to another storage location of the same warehouse. The
 * product totals do not change, sellers see nothing and no business event is published (TL-34). Locks: the product's
 * stock row, then the two stock items by ID, then the units by ID; opposite moves of a product therefore run one after
 * the other.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockMoveService {

    private final StockMoveRepository moves;
    private final StockMoveQueryRepository queries;
    private final StockRepository stock;
    private final StockRowRepository rows;
    private final AuditEventPublisher audit;
    private final Clock clock;

    @Transactional
    public StockMoveDetailResponse create(CurrentUser user, CreateStockMoveRequest request) {
        Product product = rows.product(request.productId())
                .orElseThrow(() -> ApiException.notFound("Product not found."));
        boolean serialized = product.trackingMode() == TrackingMode.SERIALIZED;
        checkShape(serialized, request);
        // E4: every way a location cannot be used is the same answer, so nothing about other warehouses leaks
        Location from = rows.location(request.fromLocationId())
                .filter(l -> user.warehouseScope().canAccess(l.warehouseId()))
                .orElseThrow(() -> invalidLocation("The source must be a location of one of your warehouses."));
        Location to = rows.location(request.toLocationId())
                .filter(l -> l.active() && l.type() == LocationType.STORAGE
                        && l.warehouseId().equals(from.warehouseId()))
                .orElseThrow(() -> invalidLocation(
                        "The target must be an active storage location of the source's warehouse."));

        stock.lockProductForMove(request.productId(), product.sellerId());
        Map<UUID, Item> items = rows.lockItems(request.productId(),
                List.of(request.fromLocationId(), request.toLocationId()));
        Item source = items.get(request.fromLocationId());
        List<Unit> units = serialized ? units(request) : List.of();
        int quantity = serialized ? units.size() : request.quantity();
        requireUnreserved(source, quantity);
        Item target = items.get(request.toLocationId());
        if (target == null) {
            target = rows.createItem(product.sellerId(), request.productId(), product.trackingMode(),
                    from.warehouseId(), request.toLocationId(), user.userId());
        }

        // taken under the lock, so that the order of the history is the order of the changes
        var move = new NewMove(Ids.newId(), product.sellerId(), request.productId(), product.sku(),
                product.trackingMode(), from.warehouseId(), request.fromLocationId(), request.toLocationId(),
                source.id(), target.id(), quantity, request.note(), user.userId(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS), units.stream().map(Unit::id).toList());
        moves.changeCounters(move);
        moves.insert(move);
        if (serialized) {
            moves.moveUnits(move);
        }
        audit(move, from, to, units);
        return queries.find(user.warehouseScope(), move.id()).orElseThrow();
    }

    /** Staff only: {@code STOCK_MOVED} is not on the seller-visible allowlist (UC-ACTIVITY-002). No note. */
    private void audit(NewMove move, Location from, Location to, List<Unit> units) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", move.sku());
        details.put("fromLocationCode", from.code());
        details.put("toLocationCode", to.code());
        details.put("quantity", move.quantity());
        if (!units.isEmpty()) {
            details.put("unitBarcodes", units.stream().map(Unit::barcode).sorted().toList());
        }
        audit.record("STOCK_MOVED", "STOCK_MOVE", move.id(), move.sellerId(), move.warehouseId(), details);
    }

    /** E8. */
    private static void checkShape(boolean serialized, CreateStockMoveRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        if (request.fromLocationId().equals(request.toLocationId())) {
            errors.add(new FieldViolation("toLocationId", "INVALID", "must differ from fromLocationId"));
        }
        List<String> barcodes = request.unitBarcodes();
        if (serialized) {
            if (request.quantity() != null) {
                errors.add(new FieldViolation("quantity", "NOT_ALLOWED", "is not allowed for serialized products"));
            }
            if (barcodes == null || barcodes.isEmpty()) {
                errors.add(new FieldViolation("unitBarcodes", "REQUIRED", "is required for serialized products"));
            } else if (new HashSet<>(barcodes).size() != barcodes.size()) {
                errors.add(new FieldViolation("unitBarcodes", "DUPLICATE", "must name each barcode once"));
            }
        } else {
            if (request.quantity() == null) {
                errors.add(new FieldViolation("quantity", "REQUIRED", "is required for this product"));
            }
            if (barcodes != null) {
                errors.add(new FieldViolation("unitBarcodes", "NOT_ALLOWED", "is for serialized products only"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    errors);
        }
    }

    /**
     * Locks the units and checks every one: an {@code AVAILABLE} unit of the product at the source. An unknown barcode
     * is reported before a reserved unit.
     */
    private List<Unit> units(CreateStockMoveRequest request) {
        List<String> barcodes = request.unitBarcodes();
        List<Unit> locked = rows.lockUnits(request.productId(), barcodes);
        Map<String, Unit> byBarcode = StockRowRepository.byBarcode(locked);

        List<FieldViolation> unknown = new ArrayList<>();
        boolean reserved = false;
        for (int i = 0; i < barcodes.size(); i++) {
            Unit unit = byBarcode.get(barcodes.get(i));
            boolean here = unit != null && request.fromLocationId().equals(unit.locationId());
            if (here && unit.status() == UnitStatus.RESERVED) {
                reserved = true;
            } else if (!here || unit.status() != UnitStatus.AVAILABLE) {
                unknown.add(new FieldViolation("unitBarcodes[" + i + "]", "UNKNOWN_UNIT_BARCODE",
                        "is not an available unit of this product at the source location"));
            }
        }
        if (!unknown.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNKNOWN_UNIT_BARCODE",
                    "Not every barcode names a unit that can be moved from here.", unknown);
        }
        if (reserved) {
            throw reservedStock();
        }
        return locked;
    }

    /** E5 and E6: only what is on hand moves, and of that only what no order is promised. */
    private static void requireUnreserved(Item source, int quantity) {
        if (source == null || quantity > source.onHand()) {
            throw ApiException.unprocessable("NEGATIVE_STOCK_NOT_ALLOWED",
                    "The source location does not hold that many of the product.");
        }
        if (quantity > source.onHand() - source.reserved()) {
            throw reservedStock();
        }
    }

    private static ApiException reservedStock() {
        return ApiException.unprocessable("RESERVED_STOCK_PROTECTED",
                "The stock is reserved for orders and cannot be moved.");
    }

    private static ApiException invalidLocation(String detail) {
        return ApiException.unprocessable("INVALID_LOCATION", detail);
    }
}
