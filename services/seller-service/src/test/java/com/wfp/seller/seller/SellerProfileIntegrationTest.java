package com.wfp.seller.seller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.common.security.Roles;
import com.wfp.seller.support.IntegrationTestBase;
import com.wfp.seller.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-SELLER-007 ("l_"), UC-SELLER-008 ("me_"), UC-SELLER-009 ("a_") and the dev seed. */
class SellerProfileIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/sellers";
    private static final String ADDRESS = """
            {"line1":"Main Street 1","line2":"Floor 2","city":"Izmir","postalCode":"35000","region":"Aegean","country":"TR"}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired ApplicationContext context;

    final UUID admin = UUID.randomUUID();
    final String adminToken = staff(admin, Roles.ADMIN);
    final String marker = "m" + UUID.randomUUID().toString().replace("-", "");

    private static String staff(UUID user, String role) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role, "offline_access"), null, null, null);
    }

    private static String sellerToken(UUID user, UUID seller) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(Roles.SELLER), seller.toString(), null, null);
    }

    private UUID seller(String company, String contact, String status) {
        UUID id = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO seller_application (id, applicant_user_id, company_name, contact_name, phone, address_line1,
                    address_city, address_country, status, decided_by_user_id, decided_at)
                VALUES (?, ?, ?, ?, '+905551234567', 'Main Street 1', 'Izmir', 'TR', 'APPROVED', ?, now())""")
                .params(application, user, company, contact, admin).update();
        jdbc.sql("""
                INSERT INTO seller (id, application_id, keycloak_user_id, company_name, contact_name, phone,
                    address_line1, address_line2, address_city, address_postal_code, address_region, address_country,
                    tax_number, provisioning_status, provisioning_synced_at, created_by)
                VALUES (?, ?, ?, ?, ?, '+905551234567', 'Main Street 1', 'Floor 2', 'Izmir', '35000', 'Aegean', 'TR',
                    'TR-1', ?, now(), ?)""")
                .params(id, application, user, company, contact, status, admin).update();
        return id;
    }

    private void job(UUID seller, int minutesAgo, int attempts, String error) {
        jdbc.sql("""
                INSERT INTO keycloak_sync_job (id, seller_id, keycloak_user_id, trigger, status, attempt_count,
                    last_error, last_attempt_at, completed_at, created_at, created_by)
                VALUES (gen_random_uuid(), ?, gen_random_uuid(), 'APPROVAL', 'FAILED', ?, ?, now(), now(),
                    now() - make_interval(mins => ?), ?)""").params(seller, attempts, error, minutesAgo, admin).update();
    }

    private ResultActions read(String token, String path, String... params) throws Exception {
        var request = get(path).header(HttpHeaders.AUTHORIZATION, token);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private ResultActions save(String token, Object target, String body) throws Exception {
        MockHttpServletRequestBuilder request = put(PATH + "/" + target).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request);
    }

    private List<String> names(String... params) throws Exception {
        String body = read(adminToken, PATH, params).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        List<String> names = new ArrayList<>();
        json.readTree(body).path("content").forEach(item -> names.add(item.path("companyName").asString()));
        return names;
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT * FROM seller WHERE id = ?").param(id).query().singleRow();
    }

    private List<JsonNode> audits(UUID id) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list().stream().map(json::readTree).toList();
    }

    private static String own(String contact, String phone, String taxNumber, int version) {
        return "{\"contactName\":\"" + contact + "\",\"phone\":\"" + phone + "\",\"address\":" + ADDRESS
                + (taxNumber == null ? "" : ",\"taxNumber\":\"" + taxNumber + "\"") + ",\"version\":" + version + "}";
    }

    private static String withCompany(String company, String ownBody) {
        return "{\"companyName\":\"" + company + "\"," + ownBody.substring(1);
    }

    // ---- UC-SELLER-007 ----

    @Test
    void l_filtersAndSorts() throws Exception {
        seller(marker + " beta", "Zoe", "SYNCED");
        seller(marker + " Alpha", "Jane 100%", "PENDING");
        seller(marker + " gamma", "Zoe", "FAILED");
        jdbc.sql("UPDATE seller SET created_at = now() - interval '1 day' WHERE company_name = ?").param(marker + " gamma")
                .update();

        assertThat(names("q", marker)).containsExactly(marker + " Alpha", marker + " beta", marker + " gamma");
        assertThat(names("q", marker.toUpperCase(java.util.Locale.ROOT), "sort", "companyName,desc"))
                .containsExactly(marker + " gamma", marker + " beta", marker + " Alpha");
        assertThat(names("q", marker, "sort", "createdAt")).first().isEqualTo(marker + " gamma");
        assertThat(names("q", marker, "provisioningStatus", "SYNCED", "provisioningStatus", "FAILED"))
                .containsExactly(marker + " beta", marker + " gamma");
        assertThat(names("q", marker, "provisioningStatus", "")).hasSize(3);
        assertThat(names("q", "100%", "size", "100")).contains(marker + " Alpha").doesNotContain(marker + " beta");
        read(adminToken, PATH, "q", marker, "size", "1", "page", "1").andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].companyName").value(marker + " beta"))
                .andExpect(jsonPath("$.content[0].country").value("TR"))
                .andExpect(jsonPath("$.content[0].provisioningStatus").value("SYNCED"))
                .andExpect(jsonPath("$.content[0].phone").doesNotExist())
                .andExpect(jsonPath("$.page.totalElements").value(3));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"sort|phone", "sort|companyName,up", "sort|companyName,asc,x", "sort|''",
            "provisioningStatus|LOST", "page|-1", "size|101"})
    void l_e2_invalidParameters(String name, String value) throws Exception {
        read(adminToken, PATH, name, value).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void l_detail_syncJobIsForAdminsOnly_theLatestCounts() throws Exception {
        UUID id = seller(marker, "Jane", "FAILED");
        job(id, 60, 10, "old");
        job(id, 1, 7, "new");
        read(adminToken, PATH + "/" + id).andExpect(status().isOk()).andExpect(jsonPath("$.companyName").value(marker))
                .andExpect(jsonPath("$.applicationId").exists()).andExpect(jsonPath("$.address.region").value("Aegean"))
                .andExpect(jsonPath("$.attemptCount").value(7)).andExpect(jsonPath("$.lastError").value("new"))
                .andExpect(jsonPath("$.lastAttemptAt").exists());
        for (String role : List.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER)) {
            read(staff(UUID.randomUUID(), role), PATH + "/" + id).andExpect(status().isOk())
                    .andExpect(jsonPath("$.provisioningStatus").value("FAILED"))
                    .andExpect(jsonPath("$.attemptCount").doesNotExist())
                    .andExpect(jsonPath("$.lastError").doesNotExist())
                    .andExpect(jsonPath("$.lastAttemptAt").doesNotExist());
            read(staff(UUID.randomUUID(), role), PATH).andExpect(status().isOk());
        }
    }

    @Test
    void l_e1_e3_errors() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        read(adminToken, PATH + "/" + UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        read(adminToken, PATH + "/no-uuid").andExpect(status().isBadRequest());
        for (String path : List.of(PATH, PATH + "/" + id)) {
            read(sellerToken(UUID.randomUUID(), id), path).andExpect(status().isForbidden());
            read(staff(UUID.randomUUID(), "uma_authorization"), path).andExpect(status().isForbidden());
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void l_alt2_internalList_servicesOnly_orderedById() throws Exception {
        seller(marker + " 1", "Jane", "SYNCED");
        seller(marker + " 2", "Jane", "SYNCED");
        String body = read(staff(UUID.randomUUID(), Roles.SERVICE), "/internal/v1/sellers", "size", "100")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> ids = new ArrayList<>();
        json.readTree(body).path("content").forEach(item -> ids.add(item.path("id").asString()));
        assertThat(ids).hasSizeGreaterThanOrEqualTo(2).isSorted();
        read(adminToken, "/internal/v1/sellers").andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/sellers")).andExpect(status().isUnauthorized());
    }

    // ---- UC-SELLER-008 ----

    @Test
    void me_ac1_returnsOnlyTheSellerOfTheToken() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        String body = read(sellerToken(UUID.randomUUID(), id), PATH + "/me").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(json.readTree(body).path("id").asString()).isEqualTo(id.toString());
        assertThat(json.readTree(body).propertyNames()).containsExactlyInAnyOrder("id", "companyName", "contactName",
                "phone", "address", "taxNumber", "createdAt", "updatedAt", "version");
        read(sellerToken(UUID.randomUUID(), UUID.randomUUID()), PATH + "/me").andExpect(status().isNotFound());
        read(adminToken, PATH + "/me").andExpect(status().isForbidden());
        read(staff(UUID.randomUUID(), Roles.WAREHOUSE_WORKER), PATH + "/me").andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void me_ac2_alt1_updateReplacesTheFields_auditHasNamesOnly() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        UUID user = UUID.randomUUID();
        save(sellerToken(user, id), "me", own("  Joe Private  ", "+4930999", null, 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contactName").value("Joe Private")).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.taxNumber").doesNotExist()).andExpect(jsonPath("$.companyName").value(marker));
        assertThat(row(id)).containsEntry("contact_name", "Joe Private").containsEntry("phone", "+4930999")
                .containsEntry("tax_number", null).containsEntry("updated_by", user).containsEntry("version", 1L);
        assertThat(audits(id)).singleElement().satisfies(audit -> {
            assertThat(audit.findValue("action").asString()).isEqualTo("SELLER_PROFILE_UPDATED");
            assertThat(audit.findValue("actorId").asString()).isEqualTo(user.toString());
            assertThat(audit.findValue("actorRoles").toString()).isEqualTo("[\"SELLER\"]");
            assertThat(audit.findValue("sellerId").asString()).isEqualTo(id.toString());
            assertThat(audit.findValue("details").toString())
                    .isEqualTo("{\"changedFields\":[\"contactName\",\"phone\",\"taxNumber\"]}");
            assertThat(audit.toString()).doesNotContain("Joe Private", "+4930999");
        });
    }

    @Test
    void me_ac4_ac5_staleVersion_andNoChange_writeNothing() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        String token = sellerToken(UUID.randomUUID(), id);
        save(token, "me", own("Joe", "+4930999", null, 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        save(token, "me", own("Jane", "+905551234567", "TR-1", 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        assertThat(row(id)).containsEntry("version", 0L).containsEntry("contact_name", "Jane")
                .containsEntry("updated_by", null);
        assertThat(audits(id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"companyName", "contactName", "phone", "address", "address.city", "address.country",
            "taxNumber", "version"})
    void me_ac3_ac6_validation(String field) throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        String valid = own("Joe", "+4930999", "T", 0);
        String body = switch (field) {
            case "companyName" -> withCompany("Other", valid);
            case "contactName" -> own(" ", "+4930999", "T", 0);
            case "phone" -> own("Joe", "030999", "T", 0);
            case "address" -> valid.replace(ADDRESS, "null");
            case "address.city" -> valid.replace("Izmir", "x".repeat(101));
            case "address.country" -> valid.replace("\"TR\"", "\"XX\"");
            case "taxNumber" -> own("Joe", "+4930999", "x".repeat(51), 0);
            default -> valid.replace("\"version\":0", "\"version\":null");
        };
        String answer = save(sellerToken(UUID.randomUUID(), id), "me", body).andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED")).andReturn().getResponse().getContentAsString();
        assertThat(answer).contains("\"" + field + "\"");
        assertThat(row(id)).containsEntry("version", 0L).containsEntry("company_name", marker);
    }

    @Test
    void me_e3_e4_errors() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        save(sellerToken(UUID.randomUUID(), id), "me", "{").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        save(sellerToken(UUID.randomUUID(), UUID.randomUUID()), "me", own("Joe", "+4930999", null, 0))
                .andExpect(status().isNotFound());
        save(adminToken, "me", own("Joe", "+4930999", null, 0)).andExpect(status().isForbidden());
        mvc.perform(put(PATH + "/me").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    // ---- UC-SELLER-009 ----

    @Test
    void a_ac1_ac2_adminChangesEveryField() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        String body = withCompany(marker + " GmbH", own("Joe", "+4930999", "T-2", 0)).replace("Izmir", "Berlin");
        save(adminToken, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.companyName").value(marker + " GmbH"))
                .andExpect(jsonPath("$.address.city").value("Berlin")).andExpect(jsonPath("$.taxNumber").value("T-2"));
        assertThat(row(id)).containsEntry("updated_by", admin).containsEntry("provisioning_status", "SYNCED");
        assertThat(audits(id)).singleElement().satisfies(audit -> {
            assertThat(audit.findValue("actorRoles").toString()).isEqualTo("[\"ADMIN\"]");
            assertThat(audit.findValue("details").toString()).isEqualTo(
                    "{\"changedFields\":[\"companyName\",\"contactName\",\"phone\",\"address\",\"taxNumber\"]}");
        });
        // the same values again change nothing
        save(adminToken, id, body.replace("\"version\":0", "\"version\":1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        assertThat(audits(id)).hasSize(1);
    }

    @Test
    void a_errors() throws Exception {
        UUID id = seller(marker, "Jane", "SYNCED");
        String body = withCompany(marker, own("Joe", "+4930999", null, 0));
        save(adminToken, UUID.randomUUID(), body).andExpect(status().isNotFound());
        save(adminToken, id, body.replace("\"version\":0", "\"version\":3")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        save(adminToken, id, own("Joe", "+4930999", null, 0)).andExpect(status().is(422));
        for (String role : List.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER)) {
            save(staff(UUID.randomUUID(), role), id, body).andExpect(status().isForbidden());
        }
        save(sellerToken(UUID.randomUUID(), id), id, body).andExpect(status().isForbidden());
        assertThat(row(id)).containsEntry("version", 0L);
        assertThat(audits(id)).isEmpty();
    }

    // ---- dev seed ----

    @Test
    void devSeed_createsTheSampleSellerOnce_andOnlyInProfileDev() throws Exception {
        assertThat(context.getBeansOfType(DevSeed.class)).isEmpty();
        assertThat(DevSeed.class.getAnnotation(org.springframework.context.annotation.Profile.class).value())
                .containsExactly("dev");
        var seed = new DevSeed(jdbc);
        seed.run(null);
        seed.run(null);
        assertThat(jdbc.sql("SELECT count(*) FROM seller WHERE keycloak_user_id = ?").param(DevSeed.SELLER_USER)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(row(DevSeed.SELLER)).containsEntry("provisioning_status", "SYNCED");
        read(sellerToken(DevSeed.SELLER_USER, DevSeed.SELLER), PATH + "/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.companyName").value("Sample Seller"));
    }
}
