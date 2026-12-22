package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.FieldViolation;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.CreateShipmentRequest;
import com.wfp.inbound.shipment.dto.ShipmentContent;
import com.wfp.inbound.shipment.dto.ShipmentLineRequest;
import com.wfp.inbound.shipment.dto.ShipmentPackageRequest;
import com.wfp.inbound.shipment.dto.ShipmentResponse;
import com.wfp.inbound.shipment.dto.ShipmentSummaryResponse;
import com.wfp.inbound.shipment.dto.UpdateShipmentRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Drafts and the seller view (UC-INBOUND-001, 002, 006). Drafts are private: no event and no audit entry. */
@Service
public class InboundShipmentService {

    private static final int MAX_SERIALIZED_UNITS = 2_000;
    /** Java knows far later dates than PostgreSQL can store. */
    private static final int MAX_YEAR = 9999;

    private final InboundShipmentRepository shipments;
    private final ShipmentQueryRepository queries;
    private final ReadModels readModels;
    private final JdbcClient jdbc;
    private final Clock clock;

    InboundShipmentService(InboundShipmentRepository shipments, ShipmentQueryRepository queries, ReadModels readModels,
                           JdbcClient jdbc, Clock clock) {
        this.shipments = shipments;
        this.queries = queries;
        this.readModels = readModels;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public ShipmentResponse create(CurrentUser user, CreateShipmentRequest request) {
        UUID sellerId = requireSeller(user);
        Map<UUID, ReadModels.Product> products = checkLines(sellerId, request.lines());
        ReadModels.Warehouse warehouse = readModels.receivingWarehouse()
                .orElseThrow(() -> ApiException.unprocessable("NO_RECEIVING_WAREHOUSE",
                        "No receiving address is currently available; please try again later."));
        checkArrivalDate(request.expectedArrivalDate(), warehouse.timeZone());

        Instant now = now();
        var shipment = new InboundShipment(nextNumber(), sellerId, warehouse, request.expectedArrivalDate(),
                user.userId(), now);
        addContent(shipment, request, products, now);
        return ShipmentResponse.from(shipments.saveAndFlush(shipment));
    }

    @Transactional
    public ShipmentResponse update(CurrentUser user, UUID shipmentId, UpdateShipmentRequest request) {
        UUID sellerId = requireSeller(user);
        InboundShipment shipment = shipments.findForUpdate(shipmentId, sellerId)
                .orElseThrow(InboundShipmentService::notFound);
        if (shipment.getStatus() != ShipmentStatus.DRAFT) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "Only a draft can be edited.");
        }
        if (!shipment.getVersion().equals(request.version())) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The shipment was changed in the meantime. Reload it and try again.");
        }
        Map<UUID, ReadModels.Product> products = checkLines(sellerId, request.lines());
        // the shipment keeps its warehouse, also an inactive one, until it is submitted (UC-INBOUND-002 A1)
        ReadModels.Warehouse assigned = readModels.warehouse(shipment.getWarehouseId()).orElseThrow(() ->
                new IllegalStateException("Warehouse of shipment " + shipmentId + " is not in the read model"));
        checkArrivalDate(request.expectedArrivalDate(),
                readModels.receivingWarehouse().orElse(assigned).timeZone());
        if (hasContent(shipment, request)) {
            return ShipmentResponse.from(shipment); // TL-7
        }

        Instant now = now();
        // the old rows must be gone before new ones take the same numbers
        shipment.removeContent();
        shipments.flush();
        shipment.edit(ShipTo.of(assigned.address()), request.expectedArrivalDate(), user.userId(), now);
        addContent(shipment, request, products, now);
        return ShipmentResponse.from(shipments.saveAndFlush(shipment));
    }

    @Transactional(readOnly = true)
    public ShipmentResponse get(CurrentUser user, UUID shipmentId) {
        return (user.isAdmin() ? shipments.findById(shipmentId)
                : shipments.findByIdAndSellerId(shipmentId, user.requireSellerId()))
                .map(ShipmentResponse::from).orElseThrow(InboundShipmentService::notFound);
    }

    /** @param sellerId honoured for admins only; sellers always get their own shipments (BR-1) */
    @Transactional(readOnly = true)
    public Page<ShipmentSummaryResponse> list(CurrentUser user, String sellerId, List<ShipmentStatus> statuses,
                                              String numberPrefix, Instant createdFrom, Instant createdTo,
                                              ShipmentSort sort, int page, int size) {
        checkStorable("createdFrom", createdFrom);
        checkStorable("createdTo", createdTo);
        UUID seller = user.isAdmin() ? parseSellerId(sellerId) : user.requireSellerId();
        var filter = new ShipmentQueryRepository.Filter(seller, statuses, numberPrefix, createdFrom, createdTo);
        return queries.search(filter, sort, page, size);
    }

    private static UUID parseSellerId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.strip());
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidParameter("sellerId", "INVALID_FORMAT", "must be a UUID");
        }
    }

    private static UUID requireSeller(CurrentUser user) {
        if (!user.isSeller()) {
            throw new AccessDeniedException("Only sellers change shipments");
        }
        return user.requireSellerId();
    }

    /** The product rules of UC-INBOUND-001 E6 to E9; returns the products by ID. */
    private Map<UUID, ReadModels.Product> checkLines(UUID sellerId, List<ShipmentLineRequest> lines) {
        Set<UUID> seen = new HashSet<>();
        rejectLines(lines, line -> !seen.add(line.productId()), "productId", "DUPLICATE_PRODUCT_LINE",
                "Each product can be on one line only.");
        Map<UUID, ReadModels.Product> products = readModels.products(sellerId, seen);
        rejectLines(lines, line -> !products.containsKey(line.productId()), "productId", "PRODUCT_NOT_FOUND",
                "The product does not exist.");
        rejectLines(lines, line -> !products.get(line.productId()).active(), "productId", "PRODUCT_INACTIVE",
                "The product is not active.");
        rejectLines(lines, line -> line.expectedQuantity() > MAX_SERIALIZED_UNITS
                        && products.get(line.productId()).trackingMode() == TrackingMode.SERIALIZED,
                "expectedQuantity", "TOO_MANY_UNITS", "A line of a serialized product can hold at most 2,000 units.");
        return products;
    }

    private static void rejectLines(List<ShipmentLineRequest> lines, Predicate<ShipmentLineRequest> wrong, String field,
                                    String code, String message) {
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (wrong.test(lines.get(i))) {
                errors.add(new FieldViolation("lines[" + i + "]." + field, code, message));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message, errors);
        }
    }

    /** PO-6: "today" is the date at the receiving warehouse. */
    private void checkArrivalDate(LocalDate date, ZoneId zone) {
        if (date != null && date.isBefore(LocalDate.ofInstant(clock.instant(), zone))) {
            throw invalidArrivalDate("DATE_IN_PAST", "must be today or later");
        }
        if (date != null && date.getYear() > MAX_YEAR) {
            throw invalidArrivalDate("INVALID_DATE", "must be before the year 10000");
        }
    }

    private static ApiException invalidArrivalDate(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                List.of(new FieldViolation("expectedArrivalDate", code, message)));
    }

    private static void checkStorable(String parameter, Instant value) {
        int year = value == null ? 1 : value.atOffset(ZoneOffset.UTC).getYear();
        if (year < 1 || year > MAX_YEAR) {
            throw ApiException.invalidParameter(parameter, "INVALID_FORMAT", "must be between the years 1 and 9999");
        }
    }

    private static boolean hasContent(InboundShipment shipment, ShipmentContent content) {
        return Objects.equals(shipment.getExpectedArrivalDate(), content.expectedArrivalDate())
                && shipment.getLines().stream()
                .map(l -> new ShipmentLineRequest(l.getProductId(), l.getExpectedQuantity())).toList()
                .equals(content.lines())
                && shipment.getPackages().stream()
                .map(p -> new ShipmentPackageRequest(p.getCarrier(), p.getTrackingNumber())).toList()
                .equals(content.packages());
    }

    private static void addContent(InboundShipment shipment, ShipmentContent content,
                                   Map<UUID, ReadModels.Product> products, Instant now) {
        content.lines().forEach(l -> shipment.addLine(products.get(l.productId()), l.expectedQuantity(), now));
        content.packages().forEach(p -> shipment.addPackage(p.carrier(), p.trackingNumber(), now));
    }

    private String nextNumber() {
        return "IN-%08d".formatted(jdbc.sql("SELECT nextval('inbound_shipment_number_seq')")
                .query(Long.class).single());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static ApiException notFound() {
        return ApiException.notFound("The inbound shipment does not exist.");
    }
}
