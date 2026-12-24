package com.wfp.inbound.common.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.inbound.support.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class FlywayMigrationIntegrationTest extends IntegrationTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void createsTheTablesOfTheService() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name
                """).query(String.class).list();

        assertThat(tables).containsExactly("flyway_schema_history", "idempotency_record",
                "inbound_line_attachment", "inbound_line_rejection", "inbound_package", "inbound_put_away",
                "inbound_put_away_item", "inbound_shipment",
                "inbound_shipment_line", "inbound_unit", "location_summary", "outbox_event", "processed_event",
                "product_summary", "warehouse_summary");
    }

    @Test
    void technicalTablesHaveTheirIndexes() {
        List<String> indexes = jdbc.sql("""
                SELECT indexname FROM pg_indexes
                WHERE tablename IN ('outbox_event', 'processed_event', 'idempotency_record')
                """).query(String.class).list();

        assertThat(indexes).containsExactlyInAnyOrder("pk_outbox_event", "uq_outbox_event_event_id",
                "ix_outbox_event_pending", "ix_outbox_event_sent_at", "pk_processed_event",
                "ix_processed_event_processed_at", "pk_idempotency_record", "ix_idempotency_record_expires_at");
    }

    @Test
    void outboxEventHasTheCanonicalColumns() {
        Map<String, String> columns = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                SELECT column_name, data_type || CASE WHEN is_nullable = 'NO' THEN ' NOT NULL' ELSE '' END AS type
                FROM information_schema.columns WHERE table_name = 'outbox_event' ORDER BY ordinal_position
                """).query(rs -> {
            columns.put(rs.getString("column_name"), rs.getString("type"));
        });

        assertThat(columns).containsExactly(
                Map.entry("seq", "bigint NOT NULL"), Map.entry("event_id", "uuid NOT NULL"),
                Map.entry("topic", "character varying NOT NULL"), Map.entry("message_key", "character varying NOT NULL"),
                Map.entry("event_type", "character varying NOT NULL"), Map.entry("subject", "character varying NOT NULL"),
                Map.entry("payload", "jsonb NOT NULL"), Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("sent_at", "timestamp with time zone"), Map.entry("attempts", "integer NOT NULL"),
                Map.entry("last_error", "character varying"));
    }

    @Test
    void applicationRoleHasDmlButNoDdl() {
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("inbound_app");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Long.class).single()).isNotNull();
        assertThatThrownBy(() -> jdbc.sql("CREATE TABLE should_fail (id int)").update())
                .rootCause().hasMessageContaining("permission denied");
    }

    // UC-INBOUND-010 BR-7: put-away records are append-only
    @Test
    void uc010_br7_theApplicationRoleCannotChangePutAwayHistory() {
        for (String table : List.of("inbound_put_away", "inbound_put_away_item")) {
            for (String sql : List.of("UPDATE " + table + " SET shipment_id = shipment_id", "DELETE FROM " + table,
                    "TRUNCATE " + table)) {
                assertThatThrownBy(() -> jdbc.sql(sql).update()).rootCause().hasMessageContaining("permission denied");
            }
        }
    }
}
