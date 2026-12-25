package com.wfp.inventory.common.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.inventory.support.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class FlywayMigrationIntegrationTest extends IntegrationTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void createsTheTablesOfTheMigrations() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name
                """).query(String.class).list();

        assertThat(tables).containsExactly("flyway_schema_history", "idempotency_record", "inventory_unit",
                "inventory_unit_history", "location_summary", "low_stock_threshold", "order_cancellation",
                "outbox_event", "processed_event", "product_stock",
                "product_summary", "quarantine_lot", "quarantine_lot_attachment", "quarantine_lot_reason", "reservation", "reservation_allocation", "reservation_allocation_unit",
                "reservation_attempt", "reservation_line", "stock_adjustment", "stock_adjustment_unit", "stock_item",
                "stock_move", "stock_move_unit",
                "stock_movement", "warehouse_summary");
    }

    /** Data model section 1: history, ledger and reservation records are append-only for the application role. */
    @Test
    void applicationRoleCannotChangeAppendOnlyTables() {
        for (String table : List.of("inventory_unit_history", "stock_movement", "reservation_line",
                "reservation_allocation", "reservation_allocation_unit", "reservation_attempt",
                "order_cancellation", "quarantine_lot_reason", "quarantine_lot_attachment", "stock_adjustment",
                "stock_adjustment_unit", "stock_move", "stock_move_unit")) {
            assertThatThrownBy(() -> jdbc.sql("DELETE FROM " + table).update())
                    .rootCause().hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql("UPDATE " + table + " SET seller_id = seller_id").update())
                    .rootCause().hasMessageContaining("permission denied");
        }
    }

    @Test
    void createsTheTrigramExtension() {
        assertThat(jdbc.sql("SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'").query(Long.class).single())
                .isEqualTo(1);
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
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("inventory_app");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Long.class).single()).isNotNull();
        assertThatThrownBy(() -> jdbc.sql("CREATE TABLE should_fail (id int)").update())
                .rootCause().hasMessageContaining("permission denied");
    }
}
