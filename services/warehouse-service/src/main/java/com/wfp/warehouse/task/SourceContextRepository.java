package com.wfp.warehouse.task;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The read model {@code task_source_context}: one row per source, holding what a task card shows. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
public class SourceContextRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** What was stored before the current event; {@code status} is null for a new row. */
    public record Stored(String status, Instant lastEventAt) {
    }

    /**
     * Creates the row if it is missing and locks it until the end of the transaction. Events of one source wait
     * for each other here, whether or not the row existed before.
     */
    public Stored lock(SourceRef source, Instant eventAt) {
        jdbc.sql("""
                        INSERT INTO task_source_context (source_type, source_id, source_number, seller_id,
                            warehouse_id, last_event_at)
                        VALUES (:type, :id, :number, :seller, :warehouse, :at)
                        ON CONFLICT (source_type, source_id) DO NOTHING""")
                .param("type", source.type().name()).param("id", source.id()).param("number", source.number())
                .param("seller", source.sellerId()).param("warehouse", source.warehouseId())
                .param("at", Timestamp.from(eventAt)).update();
        return jdbc.sql("""
                        SELECT source_status, last_event_at FROM task_source_context
                        WHERE source_type = ? AND source_id = ? FOR UPDATE""")
                .params(source.type().name(), source.id())
                .query((rs, i) -> new Stored(rs.getString("source_status"),
                        rs.getTimestamp("last_event_at").toInstant()))
                .single();
    }

    /**
     * Writes the state of the event into the locked row. {@code status} is the status the row has from now on.
     * The data (attributes are merged, lines replaced; empty keeps them) of an event that is older than the last
     * applied one never overwrites anything: it only fills attributes and lines that are still missing.
     */
    public void update(SourceRef source, Stored stored, String status, Instant eventAt,
                       Map<String, Object> attributes, Optional<List<Map<String, Object>>> lines) {
        boolean newer = !stored.lastEventAt().isAfter(eventAt);
        jdbc.sql("""
                        UPDATE task_source_context SET source_status = :status,
                            attributes = CASE WHEN :newer THEN attributes || CAST(:attributes AS jsonb)
                                ELSE CAST(:attributes AS jsonb) || attributes END,
                            lines = CASE WHEN :newer OR lines = CAST('[]' AS jsonb)
                                THEN COALESCE(CAST(:lines AS jsonb), lines) ELSE lines END,
                            last_event_at = :at, updated_at = now()
                        WHERE source_type = :type AND source_id = :id""")
                .param("type", source.type().name()).param("id", source.id()).param("status", status)
                .param("newer", newer)
                .param("attributes", json.writeValueAsString(attributes))
                .param("lines", lines.map(json::writeValueAsString).orElse(null), Types.VARCHAR)
                .param("at", Timestamp.from(newer ? eventAt : stored.lastEventAt()))
                .update();
    }
}
