package com.wfp.inventory.lowstock;

import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.lowstock.dto.LowStockThresholdResponse;
import com.wfp.inventory.lowstock.dto.SetLowStockThresholdRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The seller's low-stock thresholds (UC-INVENTORY-004); an admin reads them. */
@RestController
@RequestMapping("/api/v1/low-stock-thresholds")
@Tag(name = "low-stock-thresholds")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class LowStockThresholdController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";
    private static final String WRITER = "hasRole('SELLER')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private final LowStockThresholdService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listLowStockThresholds", summary = "List low-stock thresholds",
            description = "A seller sees own thresholds only (a sellerId parameter is ignored); an admin sees all and "
                    + "may filter by sellerId.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, sku or alertState with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of thresholds", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<LowStockThresholdResponse> list(
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "sku,asc" at the comma
        return new PagedModel<>(service.list(currentUser.require(), sellerId, http.getParameterValues("sort"),
                page, size));
    }

    @PutMapping(value = "/{productId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(WRITER)
    @Operation(operationId = "setLowStockThreshold", summary = "Set or change the threshold of a product (seller)")
    @ApiResponse(responseCode = "200", description = "The threshold; unchanged, with the same version, if the number was not different", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid productId (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    LowStockThresholdResponse set(@PathVariable UUID productId,
                                  @Valid @RequestBody SetLowStockThresholdRequest request) {
        return service.set(currentUser.require(), productId, request);
    }

    @DeleteMapping("/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(WRITER)
    @Operation(operationId = "deleteLowStockThreshold", summary = "Remove the threshold of a product (seller)")
    @ApiResponse(responseCode = "204", description = "Removed")
    @ApiResponse(responseCode = "400", description = "productId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's product, or no threshold (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    void delete(@PathVariable UUID productId) {
        service.remove(currentUser.require(), productId);
    }
}
