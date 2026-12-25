package com.wfp.warehouse.task;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.TestTokens;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** Calls of the task API as real staff members of the database. */
abstract class TaskApiTestBase extends TaskTestBase {

    record Answer(int status, JsonNode body) {
        String code() {
            return body.path("code").asString();
        }
    }

    @Autowired protected MockMvc mvc;

    protected UUID manager(UUID... warehouses) {
        return staff("WAREHOUSE_MANAGER", "ACTIVE", warehouses);
    }

    /** The token of a staff member, with the role of their record. */
    protected String as(UUID staffMemberId) {
        String role = jdbc.sql("SELECT role FROM staff_member WHERE id = ?").param(staffMemberId)
                .query(String.class).single();
        return "Bearer " + TestTokens.token(userOf(staffMemberId).toString(), List.of(role), null, null);
    }

    protected String admin() {
        return TestTokens.bearer(Roles.ADMIN);
    }

    protected Answer read(String token, String url) throws Exception {
        var request = get(url);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return answer(mvc.perform(request).andReturn().getResponse());
    }

    protected Answer send(String token, String url, String body, String idempotencyKey) throws Exception {
        var request = post(url);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return answer(mvc.perform(request).andReturn().getResponse());
    }

    protected Answer start(String token, UUID task) throws Exception {
        return send(token, "/api/v1/tasks/" + task + "/start", null, null);
    }

    protected Answer assign(String token, UUID task, UUID target, long version) throws Exception {
        return send(token, "/api/v1/tasks/" + task + "/assign",
                "{\"assigneeStaffMemberId\":\"" + target + "\",\"version\":" + version + "}", null);
    }

    private Answer answer(org.springframework.mock.web.MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString();
        return new Answer(response.getStatus(), body.isEmpty() ? json.createObjectNode() : json.readTree(body));
    }

    protected long versionOf(UUID task) {
        return jdbc.sql("SELECT version FROM task WHERE id = ?").param(task).query(Long.class).single();
    }

    protected List<JsonNode> auditsOf(UUID task) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE topic = 'audit.events' AND message_key = ?")
                .param(task.toString()).query(String.class).list().stream().map(json::readTree).toList();
    }

    protected long historyRowsOf(UUID task) {
        return jdbc.sql("SELECT count(*) FROM task_assignment WHERE task_id = ?").param(task)
                .query(Long.class).single();
    }
}
