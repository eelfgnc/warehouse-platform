package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.activity.common.security.Roles;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.TestTokens;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * UC-ACTIVITY-002 BR-2 and AC: the allowlist is configuration. This application is "restarted" with another list,
 * without any code change. Its listeners stay off, so they do not take partitions from the shared context.
 */
@TestPropertySource(properties = {
        "activity.audit.seller-visible-actions=ORDER_PICKED,STOCK_MOVED",
        "spring.kafka.listener.auto-startup=false"})
class SellerAuditAllowlistOverrideIntegrationTest extends IntegrationTestBase {

    private final UUID seller = UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired AuditEntryRepository entries;

    /** An action taken off the list is hidden, also in old entries; one put on the list appears. */
    @Test
    void overriddenListDecidesWhatOldEntriesShow() throws Exception {
        UUID picked = save("ORDER_PICKED", 0);
        UUID moved = save("STOCK_MOVED", 1);
        save("ORDER_SHIPPED", 2);
        String token = "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER),
                seller.toString(), null);

        mvc.perform(get("/api/v1/audit-entries").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", contains(moved.toString(), picked.toString())))
                .andExpect(jsonPath("$.page.totalElements").value(2));
        mvc.perform(get("/api/v1/audit-entries").param("action", "ORDER_SHIPPED")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    private UUID save(String action, int second) {
        UUID id = UUID.randomUUID();
        Instant at = Instant.parse("2026-04-02T10:00:00Z").plusSeconds(second);
        assertThat(entries.insertIfAbsent(new NewAuditEntry(id, UUID.randomUUID(), "audit.AuditRecorded.v1",
                "/fulfillment-service", "user-1", List.of("WAREHOUSE_WORKER"), seller, null, action,
                "FULFILLMENT_ORDER", id.toString(), at, null, "{}", at))).isTrue();
        return id;
    }
}
