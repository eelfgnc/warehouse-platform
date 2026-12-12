package com.wfp.catalog.support;

import com.wfp.catalog.common.error.ApiException;
import com.wfp.catalog.common.security.CurrentUser;
import com.wfp.catalog.common.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints that exist only in tests, to exercise security and error handling (the service has no product API yet). */
@RestController
@RequestMapping("/test")
class TestController {

    record Body(@NotBlank @Size(max = 5) String name) {
    }

    private final CurrentUserProvider currentUser;

    TestController(CurrentUserProvider currentUser) {
        this.currentUser = currentUser;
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

    @GetMapping("/conflict")
    String conflict() {
        throw ApiException.conflict("DUPLICATE_SKU", "SKU ABC-1 already exists.");
    }

    @GetMapping("/stale")
    String stale() {
        throw new ObjectOptimisticLockingFailureException("Product", "id");
    }

    @GetMapping("/boom")
    String boom() {
        throw new IllegalStateException("select * from secret_table failed");
    }

    @GetMapping("/number/{n}")
    int number(@PathVariable int n) {
        return n;
    }
}
