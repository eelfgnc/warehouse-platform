package com.wfp.catalog.product;

import com.wfp.catalog.common.error.dto.ProblemResponse;
import com.wfp.catalog.common.validation.NoNul;
import com.wfp.catalog.common.idempotency.IdempotencyService;
import com.wfp.catalog.common.idempotency.RequestHasher;
import com.wfp.catalog.common.security.CurrentUser;
import com.wfp.catalog.common.security.CurrentUserProvider;
import com.wfp.catalog.product.dto.CreateProductRequest;
import com.wfp.catalog.product.dto.ProductActionRequest;
import com.wfp.catalog.product.dto.ProductResponse;
import com.wfp.catalog.product.dto.UpdateProductRequest;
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
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "products")
class ProductController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String ANY_ROLE = "hasAnyRole('SELLER','WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";

    private final ProductService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    ProductController(ProductService service, CurrentUserProvider currentUser, IdempotencyService idempotency,
                      RequestHasher hasher, JsonMapper json) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('SELLER')")
    @Operation(operationId = "createProduct", summary = "Create a product (seller)")
    @ApiResponse(responseCode = "201", description = "Created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ProductResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "DUPLICATE_SKU, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateProductRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash("createProduct", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "createProduct", hash, () -> {
            ProductResponse created = service.create(user, request);
            return ResponseEntity.created(URI.create("/api/v1/products/" + created.id())).body(created);
        });
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ANY_ROLE)
    @Operation(operationId = "listProducts", summary = "List products",
            description = "A seller sees own products only (a sellerId parameter is ignored); staff see all and may filter by sellerId.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "sku, name, createdAt or updatedAt with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<ProductResponse> list(
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) @NoNul String sku,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) List<TrackingMode> trackingMode,
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "sku,asc" at the comma
        String[] rawSort = http.getParameterValues("sort");
        ProductSort sort = ProductSort.parse(rawSort == null ? null : Arrays.asList(rawSort));
        return new PagedModel<>(service.list(currentUser.require(), sellerId, q, sku, active, trackingMode, sort, page, size));
    }

    @GetMapping(value = "/{productId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ANY_ROLE)
    @Operation(operationId = "getProduct", summary = "Get a product")
    @ApiResponse(responseCode = "200", description = "The product",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ProductResponse.class)))
    @ApiResponse(responseCode = "400", description = "productId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ProductResponse get(@PathVariable UUID productId) {
        return service.get(currentUser.require(), productId);
    }

    @PutMapping(value = "/{productId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('SELLER')")
    @Operation(operationId = "updateProduct", summary = "Update a product (seller)",
            description = "Replaces all editable fields; an omitted description or barcode is cleared. Inactive products can be updated too.")
    @ApiResponse(responseCode = "200", description = "The updated product; unchanged, with the same version, if nothing was different",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ProductResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or productId is not a UUID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION, DUPLICATE_SKU", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, TRACKING_MODE_LOCKED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ProductResponse update(@PathVariable UUID productId, @Valid @RequestBody UpdateProductRequest request) {
        return service.update(currentUser.require(), productId, request);
    }

    @PostMapping(value = "/{productId}/deactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SELLER','ADMIN')")
    @Operation(operationId = "deactivateProduct", summary = "Deactivate a product (seller or admin)")
    @ApiResponse(responseCode = "200", description = "The deactivated product",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ProductResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid productId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Neither seller nor admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> deactivate(@PathVariable UUID productId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) ProductActionRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        Long version = request == null ? null : request.version();
        return action("deactivateProduct", user, idempotencyKey, version, http,
                () -> service.deactivate(user, productId, version));
    }

    @PostMapping(value = "/{productId}/reactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SELLER','ADMIN')")
    @Operation(operationId = "reactivateProduct", summary = "Reactivate a product (seller or admin)")
    @ApiResponse(responseCode = "200", description = "The reactivated product",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ProductResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid productId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Neither seller nor admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or another seller's product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> reactivate(@PathVariable UUID productId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) ProductActionRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        Long version = request == null ? null : request.version();
        return action("reactivateProduct", user, idempotencyKey, version, http,
                () -> service.reactivate(user, productId, version));
    }

    /** The product ID is part of the request URI and so of the hash: a key cannot be reused for another product. */
    private ResponseEntity<?> action(String operation, CurrentUser user, String idempotencyKey, Long version,
                                     HttpServletRequest http, Supplier<ProductResponse> change) {
        String hash = hasher.hash(operation, http.getRequestURI(), String.valueOf(version));
        return idempotency.execute(user.userId(), idempotencyKey, operation, hash, () -> ResponseEntity.ok(change.get()));
    }
}
