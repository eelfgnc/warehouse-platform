package com.wfp.warehouse.task;

import com.wfp.warehouse.task.dto.TaskAssigneeResponse;
import com.wfp.warehouse.task.dto.TaskAssignmentResponse;
import com.wfp.warehouse.task.dto.TaskLineResponse;
import com.wfp.warehouse.task.dto.TaskResponse;
import com.wfp.warehouse.task.dto.TaskSourceAttributes;
import com.wfp.warehouse.task.dto.TaskSourceResponse;
import com.wfp.warehouse.task.dto.TaskSourceSummary;
import com.wfp.warehouse.task.dto.TaskSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The read side of tasks: one statement for a page, with the assignee and the source context joined to it. */
@Repository
@RequiredArgsConstructor
class TaskSearchRepository {

    /** {@code scope} is null for a caller who sees every warehouse; the other filters may be null or empty. */
    record Filter(Collection<TaskStatus> statuses, Collection<TaskType> types, UUID warehouseId,
                  Collection<UUID> scope, UUID assigneeId, SourceType sourceType, UUID sourceId) {
    }

    record Query(String where, Map<String, Object> params) {
    }

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "t.created_at", "assignedAt", "t.assigned_at", "type", "t.type", "id", "t.id");
    private static final String COLUMNS = """
            SELECT t.*, s.first_name, s.last_name, c.source_status, c.attributes::text AS attributes,
                c.lines::text AS lines, c.source_id AS context_id""";
    private static final String JOINS = """

            LEFT JOIN staff_member s ON s.id = t.assignee_staff_member_id
            LEFT JOIN task_source_context c ON c.source_type = t.source_type AND c.source_id = t.source_id""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Page<TaskSummaryResponse> find(Filter filter, Pageable page) {
        Query query = query(filter);
        long total = jdbc.sql("SELECT count(*) FROM task t" + query.where()).params(query.params())
                .query(Long.class).single();
        var content = jdbc.sql(pageSql(query, page.getSort())).params(query.params())
                .param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query((rs, i) -> summary(rs)).list();
        return new PageImpl<>(content, page, total);
    }

    /** The page is cut first, so the joins and the line summary touch only its rows. */
    static String pageSql(Query query, Sort sort) {
        String order = orderBy(sort);
        return COLUMNS + " FROM (SELECT * FROM task t" + query.where() + " ORDER BY " + order
                + " LIMIT :limit OFFSET :offset) t" + JOINS + " ORDER BY " + order;
    }

    static Query query(Filter filter) {
        List<String> conditions = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (filter.statuses() != null && !filter.statuses().isEmpty()) {
            conditions.add("t.status IN (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.types() != null && !filter.types().isEmpty()) {
            conditions.add("t.type IN (:types)");
            params.put("types", filter.types().stream().map(Enum::name).toList());
        }
        if (filter.warehouseId() != null) {
            conditions.add("t.warehouse_id = :warehouseId");
            params.put("warehouseId", filter.warehouseId());
        }
        if (filter.scope() != null) {
            conditions.add("t.warehouse_id IN (:scope)");
            params.put("scope", filter.scope());
        }
        if (filter.assigneeId() != null) {
            conditions.add("t.assignee_staff_member_id = :assigneeId");
            params.put("assigneeId", filter.assigneeId());
        }
        if (filter.sourceType() != null || filter.sourceId() != null) {
            // the unique index starts with source_type, so a search by sourceId alone names every type
            conditions.add("t.source_type IN (:sourceTypes)");
            params.put("sourceTypes", (filter.sourceType() == null ? Arrays.stream(SourceType.values())
                    : Arrays.stream(new SourceType[] {filter.sourceType()})).map(Enum::name).toList());
        }
        if (filter.sourceId() != null) {
            conditions.add("t.source_id = :sourceId");
            params.put("sourceId", filter.sourceId());
        }
        return new Query(conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions), params);
    }

    /**
     * Only whitelisted columns reach the SQL text. A task without an assignment sorts last by {@code assignedAt}; the
     * other columns are never null and say nothing about nulls, so that an index can deliver their order.
     */
    private static String orderBy(Sort sort) {
        return String.join(", ", sort.stream()
                .map(order -> SORT_COLUMNS.get(order.getProperty()) + (order.isAscending() ? " ASC" : " DESC")
                        + ("assignedAt".equals(order.getProperty()) ? " NULLS LAST" : ""))
                .toList());
    }

    Optional<TaskResponse> findById(UUID taskId) {
        return jdbc.sql(COLUMNS + " FROM task t" + JOINS + " WHERE t.id = ?").param(taskId)
                .query((rs, i) -> detail(rs, historyOf(taskId))).optional();
    }

    private List<TaskAssignmentResponse> historyOf(UUID taskId) {
        return jdbc.sql("""
                        SELECT a.from_staff_member_id, f.first_name AS from_first, f.last_name AS from_last,
                            a.to_staff_member_id, n.first_name AS to_first, n.last_name AS to_last,
                            a.reason, a.changed_by_user_id, a.changed_at
                        FROM task_assignment a
                        LEFT JOIN staff_member f ON f.id = a.from_staff_member_id
                        LEFT JOIN staff_member n ON n.id = a.to_staff_member_id
                        WHERE a.task_id = ? ORDER BY a.changed_at, a.id""")
                .param(taskId)
                .query((rs, i) -> new TaskAssignmentResponse(
                        person(rs, "from_staff_member_id", "from_first", "from_last"),
                        person(rs, "to_staff_member_id", "to_first", "to_last"),
                        AssignmentReason.valueOf(rs.getString("reason")),
                        rs.getObject("changed_by_user_id", UUID.class), instant(rs, "changed_at")))
                .list();
    }

    private TaskSummaryResponse summary(ResultSet rs) throws SQLException {
        TaskSourceSummary source = null;
        if (rs.getObject("context_id") != null) {
            List<TaskLineResponse> lines = lines(rs);
            source = new TaskSourceSummary(rs.getString("source_status"), lines.size(),
                    lines.stream().mapToLong(TaskLineResponse::quantity).sum());
        }
        return new TaskSummaryResponse(rs.getObject("id", UUID.class), TaskType.valueOf(rs.getString("type")),
                TaskStatus.valueOf(rs.getString("status")), rs.getObject("warehouse_id", UUID.class),
                rs.getObject("seller_id", UUID.class), SourceType.valueOf(rs.getString("source_type")),
                rs.getObject("source_id", UUID.class), rs.getString("source_number"), assignee(rs),
                instant(rs, "assigned_at"), instant(rs, "started_at"), instant(rs, "created_at"),
                rs.getLong("version"), source);
    }

    private TaskResponse detail(ResultSet rs, List<TaskAssignmentResponse> history) throws SQLException {
        TaskSourceResponse source = null;
        if (rs.getObject("context_id") != null) {
            source = new TaskSourceResponse(rs.getString("source_status"),
                    json.readValue(rs.getString("attributes"), TaskSourceAttributes.class), lines(rs));
        }
        return new TaskResponse(rs.getObject("id", UUID.class), TaskType.valueOf(rs.getString("type")),
                TaskStatus.valueOf(rs.getString("status")), rs.getObject("warehouse_id", UUID.class),
                rs.getObject("seller_id", UUID.class), SourceType.valueOf(rs.getString("source_type")),
                rs.getObject("source_id", UUID.class), rs.getString("source_number"), assignee(rs),
                instant(rs, "assigned_at"), instant(rs, "started_at"), instant(rs, "created_at"),
                rs.getLong("version"), instant(rs, "completed_at"),
                rs.getObject("completed_by_user_id", UUID.class), instant(rs, "cancelled_at"),
                rs.getString("cancel_reason"), source, history);
    }

    private List<TaskLineResponse> lines(ResultSet rs) throws SQLException {
        return Arrays.asList(json.readValue(rs.getString("lines"), TaskLineResponse[].class));
    }

    private static TaskAssigneeResponse assignee(ResultSet rs) throws SQLException {
        return person(rs, "assignee_staff_member_id", "first_name", "last_name");
    }

    private static TaskAssigneeResponse person(ResultSet rs, String id, String firstName, String lastName)
            throws SQLException {
        UUID staffMemberId = rs.getObject(id, UUID.class);
        return staffMemberId == null ? null
                : new TaskAssigneeResponse(staffMemberId, rs.getString(firstName) + " " + rs.getString(lastName));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
