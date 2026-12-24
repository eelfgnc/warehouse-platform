package com.wfp.activity.common.retention;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Purges inbox rows after 30 days (ADR-0018 6.2). */
@Component
@Slf4j
@RequiredArgsConstructor
public class RetentionJob {

    static final Duration INBOX_RETENTION = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final Clock clock;

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purge() {
        int inbox = jdbc.sql("DELETE FROM processed_event WHERE processed_at < ?")
                .param(Timestamp.from(clock.instant().minus(INBOX_RETENTION))).update();
        log.info("Retention purge removed {} inbox rows", inbox);
    }
}
