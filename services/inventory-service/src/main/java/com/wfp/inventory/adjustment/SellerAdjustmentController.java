package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.dto.SellerAdjustmentResponse;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The corrections of a product as its seller sees them (UC-INVENTORY-001): changes of the total, newest first. */
@RestController
@RequestMapping("/api/v1/stock-summaries")
@Tag(name = "stock-summaries")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class SellerAdjustmentController {

    private static final String PROBLEM = "application/problem+json";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private final StockAdjustmentQueryService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(value = "/{productId}/adjustments", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SELLER','ADMIN')")
    @Operation(operationId = "listStockSummaryAdjustments", summary = "Corrections of a product's stock, newest first")
    @ApiResponse(responseCode = "200", description = "A page of corrections", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid productId or query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<SellerAdjustmentResponse> list(@PathVariable UUID productId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(service.ofProduct(currentUser.require(), productId, page, size));
    }
}
