package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-WAREHOUSE-021 step 3, one test per rule. */
class AssignmentRuleTest {

    private static final Instant EARLIER = Instant.parse("2026-03-01T08:00:00Z");
    private static final Instant LATER = Instant.parse("2026-03-02T08:00:00Z");

    private static AssignmentRule.Candidate candidate(String id, long open, Instant last) {
        return new AssignmentRule.Candidate(UUID.fromString(id), UUID.randomUUID(), open, last);
    }

    private static final String LOW = "00000000-0000-7000-8000-000000000001";
    private static final String HIGH = "f0000000-0000-7000-8000-000000000002";

    @Test
    void ac021_1_theFewestOpenTasksWin_whateverTheLastAssignment() {
        var busy = candidate(LOW, 2, null);
        var free = candidate(HIGH, 1, LATER);

        assertThat(AssignmentRule.choose(List.of(busy, free))).contains(free);
    }

    @Test
    void ac021_2_withEqualCountsTheOlderLastAssignmentWins() {
        var recent = candidate(LOW, 1, LATER);
        var older = candidate(HIGH, 1, EARLIER);

        assertThat(AssignmentRule.choose(List.of(recent, older))).contains(older);
    }

    @Test
    void ac021_2_aNeverAssignedWorkerBeatsOneWithAssignments() {
        var older = candidate(LOW, 0, EARLIER);
        var never = candidate(HIGH, 0, null);

        assertThat(AssignmentRule.choose(List.of(older, never))).contains(never);
    }

    @Test
    void step3_theFinalTieIsBrokenByTheStaffMemberId() {
        var first = candidate(LOW, 0, null);
        var second = candidate(HIGH, 0, null); // negative as a signed number, still the higher ID

        assertThat(AssignmentRule.choose(List.of(second, first))).contains(first);
    }

    @Test
    void step5_noCandidateNoChoice() {
        assertThat(AssignmentRule.choose(List.of())).isEmpty();
    }
}
