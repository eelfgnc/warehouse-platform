package com.wfp.activity.common.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.activity.support.IntegrationTestBase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class FlywayMigrationIntegrationTest extends IntegrationTestBase {

    @Autowired
    JdbcClient jdbc;

    @Test
    void createsTheTables() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name
                """).query(String.class).list();

        assertThat(tables).containsExactly("audit_entry", "flyway_schema_history", "processed_event");
    }

    @Test
    void technicalTablesHaveTheirIndexes() {
        List<String> indexes = jdbc.sql("""
                SELECT indexname FROM pg_indexes
                WHERE tablename = 'processed_event'
                """).query(String.class).list();

        assertThat(indexes).containsExactlyInAnyOrder("pk_processed_event",
                "ix_processed_event_processed_at");
    }

    @Test
    void auditEntryHasTheIndexesOfTheDataModel() {
        List<String> indexes = jdbc.sql("SELECT indexname FROM pg_indexes WHERE tablename = 'audit_entry'")
                .query(String.class).list();

        assertThat(indexes).containsExactlyInAnyOrder("pk_audit_entry", "uq_audit_entry_event_id",
                "ix_audit_entry_occurred_at", "ix_audit_entry_seller", "ix_audit_entry_warehouse",
                "ix_audit_entry_resource", "ix_audit_entry_actor");
    }

    @Test
    void applicationRoleHasDmlButNoDdl() {
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("activity_app");
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event").query(Long.class).single()).isNotNull();
        assertThatThrownBy(() -> jdbc.sql("CREATE TABLE should_fail (id int)").update())
                .rootCause().hasMessageContaining("permission denied");
    }
}
