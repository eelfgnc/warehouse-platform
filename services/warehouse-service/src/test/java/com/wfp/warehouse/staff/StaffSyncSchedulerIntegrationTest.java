package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** UC-WAREHOUSE-017: the worker polls on its own. The context is closed afterwards so that it stops polling. */
@TestPropertySource(properties = "warehouse.provisioning.sync.poll-delay=100ms")
@DirtiesContext
class StaffSyncSchedulerIntegrationTest extends StaffTestBase {

    @MockitoBean StaffIdentityProvider identityProvider;

    @Test
    void uc017_aDueJobIsPushedByTheSchedule() throws InterruptedException {
        UUID id = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status,
                    created_by) VALUES (?, ?, 'polled', 'P', 'Q', 'polled@example.test', 'WAREHOUSE_WORKER', 'ACTIVE',
                    ?)""").params(id, user, adminUser).update();
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id, status, next_attempt_at) "
                + "VALUES (?, 'PENDING', now())").param(id).update();

        verify(identityProvider, timeout(10_000)).sync(org.mockito.ArgumentMatchers.eq(user), any(), anyBoolean());

        String status = "";
        for (int i = 0; i < 100 && !status.equals("SYNCED"); i++) {
            Thread.sleep(100);
            status = (String) member("polled").get("sync_status");
        }
        assertThat(status).isEqualTo("SYNCED");
    }
}
