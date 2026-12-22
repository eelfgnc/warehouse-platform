package com.wfp.seller.support;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * For tests of the inbox pattern. seller-service consumes no events, so its migrations create no
 * {@code processed_event} table; these tests add it (ADR-0018 6.2 shape) and drop it again afterwards, so that
 * every other test runs against the production schema.
 *
 * <p>The per-class lifecycle matters: the Spring context (and so Flyway) is loaded when the test instance is
 * created, before {@code @BeforeAll}. With a static method the table could be created first, and Flyway would
 * refuse the non-empty schema.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class InboxIntegrationTestBase extends IntegrationTestBase {

    @BeforeAll
    void createInboxTable() {
        executeAsOwner("""
                CREATE TABLE processed_event (
                    event_id     uuid         NOT NULL,
                    event_type   varchar(200) NOT NULL,
                    topic        varchar(200) NOT NULL,
                    processed_at timestamptz  NOT NULL DEFAULT now(),
                    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
                )
                """);
    }

    @AfterAll
    void dropInboxTable() {
        executeAsOwner("DROP TABLE processed_event");
    }
}
