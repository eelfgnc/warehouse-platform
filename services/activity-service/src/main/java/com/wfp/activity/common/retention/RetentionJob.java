package com.wfp.activity.common.retention;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Purges inbox rows after 30 days (ADR-0018 6.2). */
@Component
public class RetentionJob {

    static final Duration INBOX_RETENTION = Duration.ofDays(30);

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    public RetentionJob(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purge() {
        int inbox = jdbc.sql("DELETE FROM processed_event WHERE processed_at < ?")
                .param(Timestamp.from(clock.instant().minus(INBOX_RETENTION))).update();
        log.info("Retention purge removed {} inbox rows", inbox);
    }
}
