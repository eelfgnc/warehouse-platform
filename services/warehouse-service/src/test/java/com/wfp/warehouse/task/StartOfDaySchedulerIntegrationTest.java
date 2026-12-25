package com.wfp.warehouse.task;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** UC-WAREHOUSE-028: the job ticks on its own. The context is closed afterwards so that it stops ticking. */
@TestPropertySource(properties = {"warehouse.start-of-day.initial-delay=100ms", "warehouse.start-of-day.tick=100ms"})
@DirtiesContext
class StartOfDaySchedulerIntegrationTest extends TaskTestBase {

    @Test
    void uc028_aDueWarehouseIsRunByTheSchedule() {
        UUID warehouse = warehouse();
        jdbc.sql("UPDATE warehouse SET day_start_time = '00:00' WHERE id = ?").param(warehouse).update();

        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("SELECT count(*) FROM start_of_day_run "
                + "WHERE warehouse_id = ? AND status = 'COMPLETED'").param(warehouse).query(Integer.class).single() > 0);
    }
}
