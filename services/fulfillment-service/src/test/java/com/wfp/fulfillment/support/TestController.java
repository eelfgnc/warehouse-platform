package com.wfp.fulfillment.support;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.idempotency.IdempotencyService;
import com.wfp.fulfillment.common.idempotency.RequestHasher;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Endpoints that exist only in tests, to exercise security and error handling (the service has no business API yet). */
@RestController
@RequestMapping("/test")
class TestController {

    record Body(@NotBlank @Size(max = 5) String name) {
    }

    record Line(@Min(1) int quantity) {
    }

    record Order(@Valid @NotEmpty List<@Valid Line> lines) {
    }

    enum Mode { A, B }

    record Item(Mode mode, List<Mode> modes, Integer count, String text) {
    }

    record Items(@Valid List<Item> items) {
    }

    final AtomicInteger executions = new AtomicInteger();
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    TestController(CurrentUserProvider currentUser, IdempotencyService idempotency, RequestHasher hasher,
                   org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
    }

    @GetMapping("/whoami")
    CurrentUser whoami() {
        return currentUser.require();
    }

    @GetMapping("/seller-only")
    @PreAuthorize("hasRole('SELLER')")
    String sellerOnly() {
        return "ok";
    }

    @PostMapping("/validate")
    String validate(@Valid @RequestBody Body body) {
        return body.name();
    }

    /** Body validation together with a constrained header: Spring then raises HandlerMethodValidationException. */
    @PostMapping("/combined")
    String combined(@RequestHeader("Idempotency-Key") @Size(max = 8) String key, @Valid @RequestBody Order order) {
        return key;
    }

    /** Strict body reading: enum values, number types, text types. */
    @PostMapping("/enum")
    String enums(@RequestBody Items body) {
        return "ok";
    }

    @GetMapping("/flag")
    boolean flag(@RequestParam boolean flag, @RequestParam(required = false) Boolean wrapper) {
        return flag;
    }

    @GetMapping("/list")
    int list(@RequestParam @Max(100) int size) {
        return size;
    }

    @GetMapping("/required-header")
    String requiredHeader(@RequestHeader("X-Required") String value) {
        return value;
    }

    @GetMapping("/required-param")
    String requiredParam(@RequestParam String q) {
        return q;
    }

    @GetMapping("/conflict")
    String conflict() {
        throw ApiException.conflict("CANCELLATION_NOT_ALLOWED", "The order can no longer be cancelled.");
    }

    @GetMapping("/stale")
    String stale() {
        throw new ObjectOptimisticLockingFailureException("FulfillmentOrder", "id");
    }

    @GetMapping("/boom")
    String boom() {
        throw new IllegalStateException("select * from secret_table failed");
    }

    @GetMapping("/too-large")
    String tooLarge() {
        throw new MaxUploadSizeExceededException(10_485_760);
    }

    @GetMapping("/number/{n}")
    int number(@PathVariable int n) {
        return n;
    }

    @GetMapping("/id/{id}")
    String id(@PathVariable UUID id) {
        return id.toString();
    }

    /** The full idempotent POST flow of the README: key header optional, failing requests release the key. */
    @PostMapping("/idempotent")
    ResponseEntity<?> idempotent(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                 @RequestParam(defaultValue = "ok") String mode, @RequestBody String body,
                                 HttpServletRequest request) {
        return idempotency.execute(currentUser.require().userId(), key, "testCreate",
                hasher.hash("testCreate", request.getRequestURI(), body), () -> {
                    int n = executions.incrementAndGet();
                    if ("return-error".equals(mode)) {
                        jdbc.sql("INSERT INTO processed_event (event_id, event_type, topic) VALUES (?, 't', 'rollback.test')")
                                .param(UUID.nameUUIDFromBytes(body.getBytes())).update();
                        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", "x"));
                    }
                    if ("fail".equals(mode)) {
                        throw ApiException.unprocessable("BUSINESS_RULE", "rule violated");
                    }
                    return ResponseEntity.status(HttpStatus.CREATED).location(URI.create("/test/idempotent/" + n))
                            .body(Map.of("execution", n));
                });
    }

    /** A secret in the response must not be stored (and so not replayed). */
    @PostMapping("/idempotent-secret")
    ResponseEntity<?> idempotentSecret(@RequestHeader("Idempotency-Key") String key, @RequestBody String body,
                                       HttpServletRequest request) {
        return idempotency.execute(currentUser.require().userId(), key, "testSecret",
                hasher.hash("testSecret", request.getRequestURI(), body),
                () -> ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", "u-1", "temporaryPassword", "s3cret")),
                stored -> { var copy = new java.util.HashMap<>((Map<?, ?>) stored); copy.remove("temporaryPassword"); return copy; });
    }
}
