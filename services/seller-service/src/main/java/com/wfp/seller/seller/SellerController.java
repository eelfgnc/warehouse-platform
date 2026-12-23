package com.wfp.seller.seller;

import com.wfp.seller.application.Text;
import com.wfp.seller.common.error.dto.ProblemResponse;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.security.CurrentUserProvider;
import com.wfp.seller.common.validation.NoNul;
import com.wfp.seller.seller.dto.OwnSellerResponse;
import com.wfp.seller.seller.dto.SellerResponse;
import com.wfp.seller.seller.dto.SellerSummaryResponse;
import com.wfp.seller.seller.dto.UpdateOwnSellerRequest;
import com.wfp.seller.seller.dto.UpdateSellerRequest;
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
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sellers")
@Tag(name = "sellers")
class SellerController {

    /** Keeps page * size within an int (api-conventions, section 6). */
    static final int MAX_PAGE = 21_474_836;

    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER', 'WAREHOUSE_WORKER')";
    private static final String SELLER = "hasRole('SELLER')";

    private final SellerProfileService service;
    private final CurrentUserProvider currentUser;

    SellerController(SellerProfileService service, CurrentUserProvider currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listSellers", summary = "List sellers (staff)",
            description = "q matches company name and contact name (substring, any case).")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "companyName or createdAt with asc or desc; repeatable. Default companyName,asc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not staff (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<SellerSummaryResponse> list(
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) List<ProvisioningStatus> provisioningStatus,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // an empty value ("provisioningStatus=") is no filter
        List<ProvisioningStatus> statuses = provisioningStatus == null ? null
                : provisioningStatus.stream().filter(Objects::nonNull).toList();
        // sort is read raw: Spring would split "companyName,asc" at the comma
        return new PagedModel<>(service.list(Text.stripToNull(q), statuses,
                SellerSort.parse(http.getParameterValues("sort")), page, size));
    }

    @GetMapping(value = "/{sellerId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getSeller", summary = "Get a seller profile (staff)")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "sellerId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not staff (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    SellerResponse get(@PathVariable UUID sellerId) {
        return service.get(currentUser.require(), sellerId);
    }

    @PutMapping(value = "/{sellerId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(operationId = "updateSeller", summary = "Update a seller profile (admin)",
            description = "Replaces the editable fields; an omitted optional field is cleared.")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST, VALIDATION_FAILED (sellerId)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    SellerResponse update(@PathVariable UUID sellerId, @Valid @RequestBody UpdateSellerRequest request) {
        CurrentUser admin = currentUser.require();
        return service.update(admin, sellerId, request);
    }

    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "getOwnSeller", summary = "Get the caller's own profile (seller)")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    OwnSellerResponse own() {
        return service.own(currentUser.require());
    }

    @PutMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "updateOwnSeller", summary = "Update the caller's own profile (seller)",
            description = "Replaces the editable fields; an omitted optional field is cleared. The company name can only "
                    + "be changed by an admin.")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    OwnSellerResponse updateOwn(@Valid @RequestBody UpdateOwnSellerRequest request) {
        return service.updateOwn(currentUser.require(), request);
    }
}
