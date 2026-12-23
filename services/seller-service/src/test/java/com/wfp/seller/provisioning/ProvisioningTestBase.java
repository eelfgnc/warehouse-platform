package com.wfp.seller.provisioning;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.common.security.Roles;
import com.wfp.seller.support.IntegrationTestBase;
import com.wfp.seller.support.TestTokens;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Creates approved sellers through the API and reads the state of their sync. */
abstract class ProvisioningTestBase extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired KeycloakSyncWorker worker;

    final UUID admin = UUID.randomUUID();
    final String adminToken = bearer(admin, Roles.ADMIN, "offline_access");

    static String bearer(UUID user, String... roles) {
        String seller = List.of(roles).contains(Roles.SELLER) ? UUID.randomUUID().toString() : null;
        return "Bearer " + TestTokens.token(user.toString(), List.of(roles), seller, null, null);
    }

    /** The database is shared: jobs left over by other tests must not be picked up here. */
    @BeforeEach
    void parkOtherJobs() {
        jdbc.sql("UPDATE keycloak_sync_job SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING'")
                .update();
    }

    /** Submits and approves an application of the user and returns the seller ID. */
    UUID approvedSeller(UUID user) throws Exception {
        String body = """
                {"companyName":"Acme","contactName":"Jane Doe","phone":"+905551234567",
                 "address":{"line1":"Main Street 1","city":"Izmir","country":"TR"}}""";
        String created = mvc.perform(post("/api/v1/seller-applications").header(HttpHeaders.AUTHORIZATION, bearer(user))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        mvc.perform(post("/api/v1/seller-applications/" + json.readTree(created).path("id").asString() + "/approve")
                .header(HttpHeaders.AUTHORIZATION, adminToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}")).andExpect(status().isOk());
        return jdbc.sql("SELECT id FROM seller WHERE keycloak_user_id = ?").param(user).query(UUID.class).single();
    }

    ResultActions retry(String token, Object sellerId) throws Exception {
        return mvc.perform(post("/api/v1/sellers/" + sellerId + "/retry-provisioning")
                .header(HttpHeaders.AUTHORIZATION, token));
    }

    void makeDue(UUID sellerId) {
        jdbc.sql("UPDATE keycloak_sync_job SET next_attempt_at = now() - interval '1 second' "
                + "WHERE seller_id = ? AND status = 'PENDING'").param(sellerId).update();
    }

    Map<String, Object> seller(UUID id) {
        return jdbc.sql("SELECT * FROM seller WHERE id = ?").param(id).query().singleRow();
    }

    /** The jobs of a seller, oldest first. */
    List<Map<String, Object>> jobs(UUID sellerId) {
        return jdbc.sql("SELECT * FROM keycloak_sync_job WHERE seller_id = ? ORDER BY created_at, id").param(sellerId)
                .query().listOfRows();
    }

    List<JsonNode> audits(UUID sellerId, String action) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq").param(sellerId.toString())
                .query(String.class).list().stream().map(json::readTree)
                .filter(event -> event.findValue("action") != null && action.equals(event.findValue("action").asString()))
                .toList();
    }
}
