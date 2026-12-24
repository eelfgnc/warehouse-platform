package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.WarehouseScope;
import com.wfp.fulfillment.inventory.InventoryClient;
import com.wfp.fulfillment.order.dto.CreateOrderRequest;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.FulfillmentOrderSummaryResponse;
import com.wfp.fulfillment.order.dto.HoldShortage;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderSummaryResponse;
import com.wfp.fulfillment.readmodel.ProductSummary;
import com.wfp.fulfillment.readmodel.ProductSummaryStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creating standard orders (UC-FULFILLMENT-001), the seller view (UC-FULFILLMENT-002) and retrying a failed
 * reservation (UC-FULFILLMENT-004), and the staff view (UC-FULFILLMENT-009).
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FulfillmentOrderService {

    /** Java knows far later dates than PostgreSQL can store. */
    private static final int MAX_YEAR = 9999;

    private final FulfillmentOrderRepository orders;
    private final OrderQueryRepository queries;
    private final ProductSummaryStore products;
    private final PickListRepository pickList;
    private final InventoryClient inventory;
    private final OrderEvents events;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    /**
     * Everything that has to hold before an order is stored: the lines against the read model, then the pre-check of
     * inventory. Not transactional on purpose: no transaction stays open during the HTTP call.
     *
     * @return the ordered products by ID
     */
    Map<UUID, ProductSummary> check(CurrentUser user, CreateOrderRequest request) {
        UUID sellerId = requireSeller(user);
        if (request.sellerId() != null && !request.sellerId().equals(sellerId)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    List.of(new FieldViolation("sellerId", "MISMATCH", "must be your own seller ID")));
        }
        Map<UUID, ProductSummary> own = checkLines(sellerId, request.lines());
        checkAvailability(sellerId, request.recipient().address().country(), request.lines());
        return own;
    }

    @Transactional
    public FulfillmentOrderResponse create(CurrentUser user, CreateOrderRequest request,
                                           Map<UUID, ProductSummary> own) {
        UUID sellerId = requireSeller(user);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var order = FulfillmentOrder.standard(nextNumber(), sellerId, request.externalOrderReference(),
                request.salesChannel(), request.recipient(), user.userId(), now);
        request.lines().forEach(l -> order.addLine(own.get(l.productId()), l.quantity()));
        orders.saveAndFlush(order);
        events.created(order);
        return FulfillmentOrderResponse.from(order, List.of(), List.of());
    }

    @Transactional(readOnly = true)
    public FulfillmentOrderResponse get(CurrentUser user, UUID orderId) {
        FulfillmentOrder order = find(user, orderId);
        return FulfillmentOrderResponse.from(order, holdShortages(order), orders.packingAttachmentIds(orderId));
    }

    /** @param sellerId honoured for admins only; sellers always get their own orders (BR-2) */
    @Transactional(readOnly = true)
    public Page<FulfillmentOrderSummaryResponse> list(CurrentUser user, String sellerId, List<OrderStatus> statuses,
                                                      OrderType type, String search, Instant createdFrom,
                                                      Instant createdTo, boolean ascending, int page, int size) {
        checkStorable("createdFrom", createdFrom);
        checkStorable("createdTo", createdTo);
        UUID seller = user.isAdmin() ? parseSellerId(sellerId) : user.requireSellerId();
        return queries.search(new OrderQueryRepository.Filter(seller, statuses, type, search, createdFrom, createdTo),
                ascending, page, size);
    }

    /** UC-FULFILLMENT-009 E1: an order outside the caller's warehouses is as unknown as one that does not exist. */
    @Transactional(readOnly = true)
    public StaffFulfillmentOrderResponse getForStaff(CurrentUser user, UUID orderId) {
        FulfillmentOrder order = orders.findById(orderId).filter(o -> o.visibleToStaff(user))
                .orElseThrow(FulfillmentOrderService::notFound);
        var shared = FulfillmentOrderResponse.from(order, holdShortages(order), orders.packingAttachmentIds(orderId));
        return StaffFulfillmentOrderResponse.from(shared, order, pickList.find(orderId));
    }

    /**
     * BR-1: the warehouses come from the token; a warehouseId filter only narrows them (A2). Admins see every order,
     * also those without a warehouse (A1).
     */
    @Transactional(readOnly = true)
    public Page<StaffFulfillmentOrderSummaryResponse> listForStaff(CurrentUser user, UUID sellerId, UUID warehouseId,
            List<OrderStatus> statuses, OrderType type, String search, boolean ascending, int page, int size) {
        WarehouseScope scope = user.warehouseScope();
        Set<UUID> warehouses = warehouseId != null ? scope.intersect(List.of(warehouseId))
                : scope.isUnrestricted() ? null : scope.warehouseIds();
        return queries.searchForStaff(
                new OrderQueryRepository.StaffFilter(sellerId, statuses, type, search, warehouses), ascending, page,
                size);
    }

    /** What the pre-check of a retry needs, read before inventory is called. */
    record RetryCandidate(UUID sellerId, String recipientCountry, List<CreateOrderRequest.Line> lines) {
    }

    /** UC-FULFILLMENT-004 E1, E5, E7. */
    @Transactional(readOnly = true)
    public RetryCandidate retryCandidate(CurrentUser user, UUID orderId, long version) {
        FulfillmentOrder order = find(user, orderId);
        requireOnHold(order);
        requireVersion(order, version);
        return new RetryCandidate(order.getSellerId(), order.getRecipient().getCountry(), order.getLines().stream()
                .map(line -> new CreateOrderRequest.Line(line.getProductId(), line.getQuantity())).toList());
    }

    /**
     * UC-FULFILLMENT-004 E2 to E4: the checks of a new order, on the unchanged lines. Not transactional on purpose:
     * no transaction stays open during the HTTP call.
     */
    void checkRetry(RetryCandidate candidate) {
        checkLines(candidate.sellerId(), candidate.lines());
        checkAvailability(candidate.sellerId(), candidate.recipientCountry(), candidate.lines());
    }

    /**
     * The order is read again, because it may have changed during the pre-check. The version is checked first, so
     * the loser of two parallel retries gets CONCURRENT_MODIFICATION whether it reads before or after the winner's
     * commit; before it, the versioned update rejects it.
     */
    @Transactional
    public FulfillmentOrderResponse retry(CurrentUser user, UUID orderId, long version) {
        FulfillmentOrder order = find(user, orderId);
        requireVersion(order, version);
        requireOnHold(order);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        order.retryReservation(user.userId(), now);
        orders.saveAndFlush(order);
        events.retried(order, user.userId(), now);
        return FulfillmentOrderResponse.from(order, List.of(), List.of());
    }

    /** A seller finds own orders only, an admin all. */
    private FulfillmentOrder find(CurrentUser user, UUID orderId) {
        return (user.isAdmin() ? orders.findById(orderId)
                : orders.findByIdAndSellerId(orderId, user.requireSellerId()))
                .orElseThrow(FulfillmentOrderService::notFound);
    }

    private static ApiException notFound() {
        return ApiException.notFound("The fulfillment order does not exist.");
    }

    private static void requireOnHold(FulfillmentOrder order) {
        if (order.getStatus() != OrderStatus.ON_HOLD) {
            throw ApiException.conflict("ORDER_NOT_ON_HOLD", "Only an order on hold can be tried again.");
        }
    }

    static void requireVersion(FulfillmentOrder order, long version) {
        if (order.getVersion() != version) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The order was changed in the meantime. Reload it and try again.");
        }
    }

    private List<HoldShortage> holdShortages(FulfillmentOrder order) {
        return order.getHoldShortages() == null ? List.of()
                : Arrays.asList(json.readValue(order.getHoldShortages(), HoldShortage[].class));
    }

    /** UC-FULFILLMENT-001 E6 to E8; inventory is not called if a line is wrong. */
    private Map<UUID, ProductSummary> checkLines(UUID sellerId, List<CreateOrderRequest.Line> lines) {
        Set<UUID> seen = new HashSet<>();
        rejectLines(lines, line -> !seen.add(line.productId()), "DUPLICATE_PRODUCT_LINE",
                "Each product can be on one line only.");
        Map<UUID, ProductSummary> own = products.findOwn(sellerId, seen).stream()
                .collect(Collectors.toMap(ProductSummary::productId, Function.identity()));
        rejectLines(lines, line -> !own.containsKey(line.productId()), "PRODUCT_NOT_FOUND",
                "The product does not exist.");
        rejectLines(lines, line -> !own.get(line.productId()).active(), "PRODUCT_INACTIVE",
                "The product is not active.");
        return own;
    }

    private static void rejectLines(List<CreateOrderRequest.Line> lines, Predicate<CreateOrderRequest.Line> wrong,
                                    String code, String message) {
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (wrong.test(lines.get(i))) {
                errors.add(new FieldViolation("lines[" + i + "].productId", code, message));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message, errors);
        }
    }

    /** E10: one entry per short product, on the line that orders it; no warehouse is named (TL-32). */
    private void checkAvailability(UUID sellerId, String recipientCountry, List<CreateOrderRequest.Line> lines) {
        List<InventoryClient.Shortage> shortages = inventory.shortages(sellerId,
                recipientCountry,
                lines.stream().map(l -> new InventoryClient.Line(l.productId(), l.quantity())).toList());
        if (shortages.isEmpty()) {
            return;
        }
        List<FieldViolation> errors = shortages.stream().map(shortage -> {
            int index = IntStream.range(0, lines.size())
                    .filter(i -> lines.get(i).productId().equals(shortage.productId())).findFirst().orElseThrow();
            return new FieldViolation("lines[" + index + "].quantity", shortage.reason(),
                    "requested " + shortage.requested() + ", available in total " + shortage.availableTotal());
        }).toList();
        boolean onlyTogether = shortages.stream().allMatch(s -> "NOT_IN_SINGLE_WAREHOUSE".equals(s.reason()));
        throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INSUFFICIENT_STOCK",
                onlyTogether ? "These items cannot be shipped together."
                        : "There is not enough stock for this order.", errors);
    }

    private static UUID requireSeller(CurrentUser user) {
        if (!user.isSeller()) {
            throw new AccessDeniedException("Only sellers create orders");
        }
        return user.requireSellerId();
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

    private static void checkStorable(String parameter, Instant value) {
        int year = value == null ? 1 : value.atOffset(ZoneOffset.UTC).getYear();
        if (year < 1 || year > MAX_YEAR) {
            throw ApiException.invalidParameter(parameter, "INVALID_FORMAT", "must be between the years 1 and 9999");
        }
    }

    private String nextNumber() {
        return "FO-%08d".formatted(jdbc.sql("SELECT nextval('fulfillment_order_number_seq')")
                .query(Long.class).single());
    }
}
