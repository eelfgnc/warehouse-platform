package com.wfp.warehouse.common.retention;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purges technical rows: sent outbox rows after 7 days, inbox rows after 30 days, expired idempotency records (ADR-0018 6),
 * and start-of-day runs after 90 days (data model 4.10).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class RetentionJob {

    static final Duration OUTBOX_RETENTION = Duration.ofDays(7);
    static final Duration INBOX_RETENTION = Duration.ofDays(30);
    static final Duration START_OF_DAY_RETENTION = Duration.ofDays(90);

    private final JdbcClient jdbc;
    private final Clock clock;

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purge() {
        Timestamp now = Timestamp.from(clock.instant());
        int outbox = jdbc.sql("DELETE FROM outbox_event WHERE sent_at IS NOT NULL AND sent_at < ?")
                .param(Timestamp.from(clock.instant().minus(OUTBOX_RETENTION))).update();
        int inbox = jdbc.sql("DELETE FROM processed_event WHERE processed_at < ?")
                .param(Timestamp.from(clock.instant().minus(INBOX_RETENTION))).update();
        int idempotency = jdbc.sql("DELETE FROM idempotency_record WHERE expires_at < ?").param(now).update();
        int runs = jdbc.sql("DELETE FROM start_of_day_run WHERE business_date < ?")
                .param(LocalDate.ofInstant(clock.instant().minus(START_OF_DAY_RETENTION), ZoneOffset.UTC)).update();
        log.info("Retention purge removed {} outbox, {} inbox, {} idempotency, {} start-of-day rows", outbox, inbox,
                idempotency, runs);
    }
}
