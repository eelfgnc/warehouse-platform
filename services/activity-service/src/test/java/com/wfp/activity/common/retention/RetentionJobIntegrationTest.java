package com.wfp.activity.common.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.activity.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class RetentionJobIntegrationTest extends IntegrationTestBase {

    @Autowired RetentionJob job;
    @Autowired JdbcClient jdbc;

    private void inbox(int ageInDays) {
        jdbc.sql("INSERT INTO processed_event (event_id, event_type, topic, processed_at) "
                        + "VALUES (?, 't', 'retention.test', now() - make_interval(days => ?))")
                .params(UUID.randomUUID(), ageInDays).update();
    }

    @Test
    void purgesOnlyInboxRowsPastTheirRetention() {
        inbox(31);
        inbox(29);

        job.purge();

        assertThat(jdbc.sql("SELECT count(*) FROM processed_event WHERE topic = 'retention.test'")
                .query(Long.class).single()).isEqualTo(1);
    }
}
