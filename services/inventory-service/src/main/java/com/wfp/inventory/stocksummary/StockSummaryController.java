package com.wfp.inventory.stocksummary;

import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.common.validation.NoNul;
import com.wfp.inventory.stocksummary.dto.StockSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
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

/** Seller view of the stock (UC-INVENTORY-001): totals per product, no warehouse data (ADR-0017 C). */
@RestController
@RequestMapping("/api/v1/stock-summaries")
@Tag(name = "stock-summaries")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockSummaryController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private final StockSummaryService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listStockSummaries", summary = "List stock totals per product",
            description = "A seller sees own products only (a sellerId parameter is ignored); an admin sees all and "
                    + "may filter by sellerId. Products without stock and inactive products are listed. q searches "
                    + "SKU and name.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, sku, name or available with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of stock totals", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StockSummaryResponse> list(
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) Boolean lowStock,
            @RequestParam(required = false) @Size(max = 200) @NoNul String q,
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "sku,asc" at the comma
        return new PagedModel<>(service.list(currentUser.require(), sellerId, productId, lowStock, q,
                http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{productId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getStockSummary", summary = "Stock totals of one product")
    @ApiResponse(responseCode = "200", description = "The totals", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "productId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StockSummaryResponse get(@PathVariable UUID productId) {
        return service.get(currentUser.require(), productId);
    }
}
