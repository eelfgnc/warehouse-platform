package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.warehouse.common.error.ApiException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The rules of UC-WAREHOUSE-026 and UC-WAREHOUSE-027 without a database. */
class TaskActionRulesTest {

    private static final UUID ME = UUID.randomUUID();

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void uc026_br1_onlyTheAssigneeStartsAnAssignedTask() {
        assertThatCode(() -> TaskActionRules.requireStartable(TaskStatus.ASSIGNED, ME, ME, 3, 3L))
                .doesNotThrowAnyException();
        assertThatCode(() -> TaskActionRules.requireStartable(TaskStatus.ASSIGNED, ME, ME, 3, null))
                .doesNotThrowAnyException();
        assertCode(() -> TaskActionRules.requireStartable(TaskStatus.ASSIGNED, UUID.randomUUID(), ME, 0, null),
                "TASK_NOT_ASSIGNED_TO_CALLER");
        assertCode(() -> TaskActionRules.requireStartable(TaskStatus.UNASSIGNED, null, ME, 0, null),
                "TASK_NOT_ASSIGNED_TO_CALLER");
    }

    @Test
    void uc026_e3e5_secondStartAndStaleVersion() {
        assertCode(() -> TaskActionRules.requireStartable(TaskStatus.IN_PROGRESS, ME, ME, 1, null),
                "TASK_ALREADY_STARTED");
        // TL-6: a sent version that does not match is always a concurrent modification
        assertCode(() -> TaskActionRules.requireStartable(TaskStatus.IN_PROGRESS, ME, ME, 1, 0L),
                "CONCURRENT_MODIFICATION");
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"COMPLETED", "CANCELLED"})
    void uc026_e4_uc027_e3_closedTasksTakeNeitherAction(TaskStatus status) {
        assertCode(() -> TaskActionRules.requireStartable(status, ME, ME, 0, null), "INVALID_STATE_TRANSITION");
        assertCode(() -> TaskActionRules.requireAssignable(status, 0, 0L), "INVALID_STATE_TRANSITION");
    }

    @Test
    void uc027_e2e5e6_versionAndTarget() {
        assertCode(() -> TaskActionRules.requireAssignable(TaskStatus.ASSIGNED, 2, 1L), "CONCURRENT_MODIFICATION");
        assertThatCode(() -> TaskActionRules.requireEligible("ACTIVE", true)).doesNotThrowAnyException();
        assertCode(() -> TaskActionRules.requireEligible("INACTIVE", true), "ASSIGNEE_INACTIVE");
        assertCode(() -> TaskActionRules.requireEligible("PROVISIONING", false), "ASSIGNEE_INACTIVE");
        assertCode(() -> TaskActionRules.requireEligible("ACTIVE", false), "ASSIGNEE_NOT_IN_WAREHOUSE");
        assertCode(() -> TaskActionRules.requireEligible(null, false), "ASSIGNEE_NOT_IN_WAREHOUSE");
    }
}
