package com.wfp.catalog.common.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.catalog.support.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class FlywayMigrationIntegrationTest extends IntegrationTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void createsTheTechnicalTablesOfAdr0018AndTheProductTable() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name
                """).query(String.class).list();

        assertThat(tables).containsExactly("flyway_schema_history", "idempotency_record", "outbox_event",
                "processed_event", "product");
    }

    @Test
    void productHasTheSkuUniquenessIndexAndTheSearchIndexes() {
        List<String> indexes = jdbc.sql("SELECT indexname FROM pg_indexes WHERE tablename = 'product' ORDER BY indexname")
                .query(String.class).list();
        assertThat(indexes).contains("pk_product", "uq_product_seller_sku", "ix_product_seller_created",
                "ix_product_created", "ix_product_sku", "ix_product_updated", "ix_product_search_trgm",
                "ix_product_barcode");
        assertThat(jdbc.sql("SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'").query(Long.class).single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT indexdef FROM pg_indexes WHERE indexname = 'uq_product_seller_sku'")
                .query(String.class).single()).contains("UNIQUE").contains("lower((sku)::text)");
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
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("catalog_app");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Long.class).single()).isNotNull();
        assertThatThrownBy(() -> jdbc.sql("CREATE TABLE should_fail (id int)").update())
                .rootCause().hasMessageContaining("permission denied");
    }
}
