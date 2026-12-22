package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.common.security.Roles;
import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

/** UC-SELLER-006 with a simulated Keycloak: job states, retry policy and the Admin's retry. */
class ProvisioningIntegrationTest extends ProvisioningTestBase {

    @MockitoBean SellerAccessGranter keycloak;

    final UUID user = UUID.randomUUID();

    private void keycloakFails() {
        doThrow(new ProvisioningException("Keycloak answered 503")).when(keycloak).grant(any(), any());
    }

    private UUID failedSeller() throws Exception {
        UUID id = approvedSeller(user);
        keycloakFails();
        for (int i = 0; i < 10; i++) {
            makeDue(id);
            assertThat(worker.processDue()).isEqualTo(1);
        }
        return id;
    }

    @Test
    void ac1_successCompletesTheJobAndTheSeller_asSystem() throws Exception {
        UUID id = approvedSeller(user);
        assertThat(worker.processDue()).isEqualTo(1);

        verify(keycloak).grant(user, id);
        assertThat(jobs(id)).singleElement().satisfies(job -> assertThat(job).containsEntry("status", "SUCCEEDED")
                .containsEntry("trigger", "APPROVAL").containsEntry("attempt_count", 0));
        assertThat(jobs(id).getFirst().get("completed_at")).isNotNull();
        assertThat(seller(id)).containsEntry("provisioning_status", "SYNCED").containsEntry("updated_by", null)
                .containsEntry("version", 1L);
        assertThat(seller(id).get("provisioning_synced_at")).isNotNull();
        assertThat(worker.processDue()).isZero();
    }

    @Test
    void ac3_failuresBackOff_theTenthIsFinal_andAudited() throws Exception {
        UUID id = approvedSeller(user);
        keycloakFails();
        List<Long> waits = new ArrayList<>();
        for (int attempt = 1; attempt <= 9; attempt++) {
            makeDue(id);
            assertThat(worker.processDue()).isEqualTo(1);
            Map<String, Object> job = jobs(id).getFirst();
            assertThat(job).containsEntry("status", "PENDING").containsEntry("attempt_count", attempt)
                    .containsEntry("last_error", "Keycloak answered 503");
            waits.add(Duration.between(((Timestamp) job.get("last_attempt_at")).toInstant(),
                    ((Timestamp) job.get("next_attempt_at")).toInstant()).toSeconds());
            assertThat(worker.processDue()).as("not due before the wait is over").isZero();
        }
        assertThat(waits).containsExactly(10L, 20L, 40L, 80L, 160L, 320L, 640L, 900L, 900L);
        assertThat(seller(id)).containsEntry("provisioning_status", "PENDING");
        assertThat(audits(id, "SELLER_PROVISIONING_FAILED")).isEmpty();

        makeDue(id);
        worker.processDue();
        assertThat(jobs(id)).singleElement().satisfies(job -> assertThat(job).containsEntry("status", "FAILED")
                .containsEntry("attempt_count", 10));
        assertThat(seller(id)).containsEntry("provisioning_status", "FAILED").containsEntry("updated_by", null);
        JsonNode audit = audits(id, "SELLER_PROVISIONING_FAILED").getFirst();
        assertThat(audit.findValue("actorId").asString()).isEqualTo("system:seller-service");
        assertThat(audit.findValue("actorRoles").toString()).isEqualTo("[\"SYSTEM\"]");
        assertThat(audit.findValue("resourceId").asString()).isEqualTo(id.toString());
        assertThat(audit.findValue("details"))
                .isEqualTo(json.readTree("{\"attempts\":10,\"lastError\":\"Keycloak answered 503\"}"));
        verify(keycloak, times(10)).grant(user, id);
    }

    @Test
    void anUnexpectedErrorCountsAsAnAttempt_andDoesNotStopTheOtherJobs() throws Exception {
        UUID broken = approvedSeller(user);
        UUID otherUser = UUID.randomUUID();
        UUID other = approvedSeller(otherUser);
        doThrow(new IllegalStateException("secret text")).when(keycloak).grant(user, broken);

        assertThat(worker.processDue()).isEqualTo(2);
        assertThat(jobs(broken).getFirst()).containsEntry("attempt_count", 1)
                .containsEntry("last_error", "Unexpected error: IllegalStateException");
        assertThat(seller(other)).containsEntry("provisioning_status", "SYNCED");
    }

    @Test
    void br4_aJobForAnotherUserThanTheSellersIsRefused() throws Exception {
        UUID id = approvedSeller(user);
        jdbc.sql("UPDATE keycloak_sync_job SET keycloak_user_id = gen_random_uuid() WHERE seller_id = ?").param(id).update();
        assertThat(worker.processDue()).isEqualTo(1);
        verifyNoInteractions(keycloak);
        assertThat(jobs(id).getFirst()).containsEntry("status", "PENDING").containsEntry("attempt_count", 1);
    }

    @Test
    void ac4_aSecondWorkerSkipsTheJobInWork() throws Exception {
        UUID id = approvedSeller(user);
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            assertThat(finish.await(20, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(keycloak).grant(any(), any());
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(worker::processDue);
            try {
                assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();
                assertThat(worker.processDue()).isZero();
            } finally {
                finish.countDown();
            }
            assertThat(first.get()).isEqualTo(1);
        }
        verify(keycloak, times(1)).grant(user, id);
    }

    @Test
    void ac5_ac6_retryWithAPendingJob_makesItDue_keepsTheAttempts() throws Exception {
        UUID id = approvedSeller(user);
        keycloakFails();
        worker.processDue();
        assertThat(worker.processDue()).isZero();

        retry(adminToken, id).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.provisioningStatus").value("PENDING")).andExpect(jsonPath("$.attemptCount").value(1))
                .andExpect(jsonPath("$.lastError").value("Keycloak answered 503"));
        assertThat(jobs(id)).hasSize(1);
        JsonNode audit = audits(id, "SELLER_PROVISIONING_RETRIED").getFirst();
        assertThat(audit.findValue("actorId").asString()).isEqualTo(admin.toString());
        assertThat(audit.findValue("actorRoles").toString()).isEqualTo("[\"ADMIN\"]");
        assertThat(audit.findValue("details"))
                .isEqualTo(json.readTree("{\"previousProvisioningStatus\":\"PENDING\",\"newJob\":false}"));

        doNothing().when(keycloak).grant(any(), any());
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(seller(id)).containsEntry("provisioning_status", "SYNCED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SYNCED", "FAILED"})
    void ac5_alt1_retryAfterTheEnd_createsANewJob(String before) throws Exception {
        UUID id;
        if (before.equals("FAILED")) {
            id = failedSeller();
        } else {
            id = approvedSeller(user);
            worker.processDue();
        }
        assertThat(seller(id)).containsEntry("provisioning_status", before);

        retry(adminToken, id).andExpect(status().isOk()).andExpect(jsonPath("$.provisioningStatus").value("PENDING"))
                .andExpect(jsonPath("$.attemptCount").value(0)).andExpect(jsonPath("$.lastError").doesNotExist());
        assertThat(seller(id)).containsEntry("updated_by", admin);
        assertThat(jobs(id)).hasSize(2).last().satisfies(job -> assertThat(job).containsEntry("trigger", "ADMIN_RETRY")
                .containsEntry("status", "PENDING").containsEntry("created_by", admin));
        assertThat(audits(id, "SELLER_PROVISIONING_RETRIED").getFirst().findValue("details"))
                .isEqualTo(json.readTree("{\"previousProvisioningStatus\":\"" + before + "\",\"newJob\":true}"));

        doNothing().when(keycloak).grant(any(), any());
        worker.processDue();
        assertThat(seller(id)).containsEntry("provisioning_status", "SYNCED");
    }

    @Test
    void alt3_sameIdempotencyKey_replaysTheAnswer() throws Exception {
        UUID id = approvedSeller(user);
        worker.processDue();
        String key = UUID.randomUUID().toString();
        List<String> answers = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            answers.add(mvc.perform(post("/api/v1/sellers/" + id + "/retry-provisioning")
                            .header(HttpHeaders.AUTHORIZATION, adminToken).header("Idempotency-Key", key))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        }
        assertThat(json.readTree(answers.get(1))).isEqualTo(json.readTree(answers.get(0)));
        assertThat(jobs(id)).hasSize(2);
        assertThat(audits(id, "SELLER_PROVISIONING_RETRIED")).hasSize(1);
    }

    @Test
    void e3_e5_errorsOfTheRetry_changeNothing() throws Exception {
        UUID id = approvedSeller(user);
        retry(adminToken, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        retry(adminToken, "no-uuid").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/sellers/" + id + "/retry-provisioning")).andExpect(status().isUnauthorized());
        for (String role : List.of(Roles.SELLER, Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER, "offline_access")) {
            retry(bearer(UUID.randomUUID(), role), id).andExpect(status().isForbidden());
        }
        assertThat(audits(id, "SELLER_PROVISIONING_RETRIED")).isEmpty();
        verify(keycloak, never()).grant(any(), any());
    }
}
