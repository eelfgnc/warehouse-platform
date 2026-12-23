package com.wfp.activity.support;

import com.wfp.activity.common.error.ApiException;
import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.common.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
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

/** Endpoints that exist only in tests, to exercise security and error handling (this skeleton has no business API yet). */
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

    private final CurrentUserProvider currentUser;

    TestController(CurrentUserProvider currentUser) {
        this.currentUser = currentUser;
    }

    @GetMapping("/whoami")
    CurrentUser whoami() {
        return currentUser.require();
    }

    @GetMapping("/manager-only")
    @PreAuthorize("hasRole('WAREHOUSE_MANAGER')")
    String managerOnly() {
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
        throw ApiException.conflict("DUPLICATE_ENTRY", "Entry ABC-1 exists more than once.");
    }

    @GetMapping("/stale")
    String stale() {
        throw new ObjectOptimisticLockingFailureException("Notification", "id");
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
}
