package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The worker as it is scheduled in production. The context is closed afterwards, or its worker would go on. */
@DirtiesContext
@TestPropertySource(properties = "seller.provisioning.poll-delay=100ms")
class ProvisioningSchedulerIntegrationTest extends ProvisioningTestBase {

    @MockitoBean SellerAccessGranter keycloak;

    @Test
    void aHangingKeycloakDoesNotStopTheOutboxRelay() throws Exception {
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            finish.await(60, TimeUnit.SECONDS);
            return null;
        }).when(keycloak).grant(any(), any());
        try {
            UUID first = approvedSeller(UUID.randomUUID());
            assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

            approvedSeller(UUID.randomUUID()); // writes more events while the worker waits
            await().atMost(Duration.ofSeconds(20)).until(() -> jdbc
                    .sql("SELECT count(*) FROM outbox_event WHERE sent_at IS NULL").query(Long.class).single() == 0);
            assertThat(finish.getCount()).as("Keycloak still hangs").isEqualTo(1);
            assertThat(seller(first)).containsEntry("provisioning_status", "PENDING");

            finish.countDown();
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> "SYNCED".equals(seller(first).get("provisioning_status")));
        } finally {
            finish.countDown();
        }
    }
}
