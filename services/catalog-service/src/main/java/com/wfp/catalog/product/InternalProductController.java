package com.wfp.catalog.product;

import com.wfp.catalog.common.error.dto.ProblemResponse;
import com.wfp.catalog.product.dto.ProductBackfillItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Service-to-service API, not routed by the gateway: only the technical role SERVICE (TL-4), no tenancy filter. */
@RestController
@RequestMapping("/internal/v1/products")
@Tag(name = "internal")
@PreAuthorize("hasRole('SERVICE')")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InternalProductController {

    private static final String PROBLEM = "application/problem+json";

    private final ProductService service;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listProductSnapshots", summary = "Product snapshots for a read-model backfill (services only)",
            description = "All sellers' products ordered by updatedAt, id. A product changed while a caller pages moves to the "
                    + "end and shifts the later pages by one, so the next page number would skip a product. Read on "
                    + "with updatedFrom = updatedAt of the last item and page 0 instead (page + 1 only if that time did "
                    + "not change), and keep the snapshot with the higher version.")
    @ApiResponse(responseCode = "200", description = "A page of snapshots", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a service client (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<ProductBackfillItem> list(
            @RequestParam(required = false) Instant updatedFrom,
            @RequestParam(defaultValue = "0") @Min(0) @Max(ProductController.MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(service.snapshots(updatedFrom, page, size));
    }
}
