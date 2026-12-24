package com.wfp.inventory.availability;

import com.wfp.inventory.availability.AvailabilityRepository.Product;
import com.wfp.inventory.availability.AvailabilityRepository.WarehouseStock;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest.Line;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.availability.dto.ShortageReason;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-011: can one warehouse ship all lines? The answer is a hint and changes nothing; the reservation can
 * still fail (BR-5). This service never calls another one (BR-6).
 */
@Service
@RequiredArgsConstructor
class AvailabilityService {

    private final AvailabilityRepository repository;

    @Transactional(readOnly = true)
    public AvailabilityCheckResponse check(CurrentUser caller, AvailabilityCheckRequest request) {
        UUID sellerId = sellerId(caller, request.sellerId());
        List<Line> lines = request.lines();
        rejectDuplicates(lines);
        List<UUID> ids = lines.stream().map(Line::productId).toList();
        Map<UUID, Boolean> active = repository.products(sellerId, ids).stream()
                .collect(Collectors.toMap(Product::id, Product::active));
        rejectUnknown(lines, active);
        List<Shortage> shortages = shortages(lines, active, repository.reservableStock(sellerId, ids));
        return new AvailabilityCheckResponse(shortages.isEmpty(), shortages);
    }

    /** A seller's ID comes from the token; {@code ADMIN} and {@code SERVICE} name it in the body (TL-32). */
    private static UUID sellerId(CurrentUser caller, UUID requested) {
        if (caller.isSeller()) {
            UUID own = caller.requireSellerId();
            if (requested != null && !requested.equals(own)) {
                throw invalid(List.of(new FieldViolation("sellerId", "SELLER_MISMATCH", "must be your own seller ID")));
            }
            return own;
        }
        if (requested == null) {
            throw invalid(List.of(new FieldViolation("sellerId", "REQUIRED", "is required")));
        }
        return requested;
    }

    private static void rejectDuplicates(List<Line> lines) {
        var seen = new HashSet<UUID>();
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (!seen.add(lines.get(i).productId())) {
                errors.add(new FieldViolation("lines[" + i + "].productId", "DUPLICATE_PRODUCT",
                        "each product can be listed only once"));
            }
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
    }

    /** Unknown and another seller's products look the same. */
    private static void rejectUnknown(List<Line> lines, Map<UUID, Boolean> active) {
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (!active.containsKey(lines.get(i).productId())) {
                errors.add(new FieldViolation("lines[" + i + "].productId", "UNKNOWN_PRODUCT",
                        "is not a product of this seller"));
            }
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
    }

    /**
     * TL-32: inactive products and products short in total come first; only if there are none and still no single
     * warehouse covers every line, all lines are {@code NOT_IN_SINGLE_WAREHOUSE}.
     */
    private static List<Shortage> shortages(List<Line> lines, Map<UUID, Boolean> active, List<WarehouseStock> stock) {
        Map<UUID, Long> totals = new HashMap<>();
        Map<UUID, Map<UUID, Long>> warehouses = new HashMap<>();
        for (WarehouseStock row : stock) {
            totals.merge(row.productId(), row.available(), Long::sum);
            warehouses.computeIfAbsent(row.warehouseId(), id -> new HashMap<>()).put(row.productId(), row.available());
        }
        List<Shortage> shortages = new ArrayList<>();
        for (Line line : lines) {
            long total = totals.getOrDefault(line.productId(), 0L);
            if (!active.get(line.productId())) {
                shortages.add(shortage(line, total, ShortageReason.PRODUCT_INACTIVE));
            } else if (total < line.quantity()) {
                shortages.add(shortage(line, total, ShortageReason.INSUFFICIENT_STOCK));
            }
        }
        boolean oneWarehouseCoversAll = warehouses.values().stream().anyMatch(available -> lines.stream()
                .allMatch(line -> available.getOrDefault(line.productId(), 0L) >= line.quantity()));
        if (shortages.isEmpty() && !oneWarehouseCoversAll) {
            lines.forEach(line -> shortages.add(shortage(line, totals.getOrDefault(line.productId(), 0L),
                    ShortageReason.NOT_IN_SINGLE_WAREHOUSE)));
        }
        return shortages;
    }

    private static Shortage shortage(Line line, long total, ShortageReason reason) {
        return new Shortage(line.productId(), line.quantity(), total, reason);
    }

    private static ApiException invalid(List<FieldViolation> errors) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.", errors);
    }
}
