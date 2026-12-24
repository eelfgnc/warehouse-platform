package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.activity.support.IntegrationTestBase;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** UC-ACTIVITY-001 BR-1, AC: UPDATE, DELETE and TRUNCATE fail for the app role and for the owner role. */
class AuditEntryImmutabilityIntegrationTest extends IntegrationTestBase {

    private static final String UPDATE = "UPDATE audit_entry SET action = 'CHANGED'";
    private static final String DELETE = "DELETE FROM audit_entry";
    private static final String TRUNCATE = "TRUNCATE audit_entry";

    @Autowired JdbcClient jdbc;
    @Autowired AuditEntryRepository entries;
    @Autowired TransactionTemplate transaction;

    private final UUID eventId = UUID.randomUUID();

    private boolean insert() {
        return transaction.execute(status -> entries.insertIfAbsent(new NewAuditEntry(UUID.randomUUID(), eventId,
                "audit.AuditRecorded.v1", "/test", "system:test", List.of("SYSTEM"), null, null, "TEST_ACTION",
                "TEST", "1", Instant.now(), null, "{}", Instant.now())));
    }

    @BeforeEach
    void row() {
        assertThat(insert()).isTrue();
    }

    @Test
    void secondInsertOfTheSameEventIsIgnored() {
        assertThat(insert()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {UPDATE, DELETE, TRUNCATE})
    void uc001_ac6_appRoleHasNoRight(String statement) {
        assertThatThrownBy(() -> jdbc.sql(statement).update())
                .rootCause().hasMessageContaining("permission denied");
    }

    @ParameterizedTest
    @ValueSource(strings = {UPDATE, DELETE, TRUNCATE})
    void uc001_ac6_triggerRejectsTheOwnerRole(String statement) {
        assertThatThrownBy(() -> executeAsOwner(statement))
                .rootCause().isInstanceOfSatisfying(SQLException.class, e -> {
                    assertThat(e.getSQLState()).isEqualTo("55000");
                    assertThat(e.getMessage()).contains("audit_entry is append-only");
                });
        assertThat(jdbc.sql("SELECT action FROM audit_entry WHERE event_id = ?").param(eventId)
                .query(String.class).single()).isEqualTo("TEST_ACTION");
    }

    @Test
    void appRoleHasSelectAndInsertOnly() {
        List<String> privileges = jdbc.sql("""
                SELECT privilege_type FROM information_schema.role_table_grants
                WHERE table_name = 'audit_entry' AND grantee = 'activity_app'
                """).query(String.class).list();

        assertThat(privileges).containsExactlyInAnyOrder("SELECT", "INSERT");
    }
}
