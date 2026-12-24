package com.wfp.inventory.availability;

import com.wfp.inventory.availability.AvailabilityRepository.Product;
import com.wfp.inventory.availability.ShortageRule.Demand;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest.Line;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import java.util.ArrayList;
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
        List<Shortage> shortages = ShortageRule.shortages(
                lines.stream().map(line -> new Demand(line.productId(), line.quantity())).toList(), active,
                repository.reservableStock(sellerId, ids));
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

    private static ApiException invalid(List<FieldViolation> errors) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.", errors);
    }
}
