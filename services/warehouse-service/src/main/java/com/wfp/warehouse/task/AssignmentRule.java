package com.wfp.warehouse.task;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** The choice of UC-WAREHOUSE-021 step 3, among candidates that already satisfy step 2. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AssignmentRule {

    /** {@code openTasks} counts all warehouses; {@code lastAssignedAt} is null for a never-assigned worker. */
    record Candidate(UUID staffMemberId, UUID userId, long openTasks, Instant lastAssignedAt) {
    }

    private static final Comparator<Candidate> ORDER = Comparator
            .comparingLong(Candidate::openTasks)
            .thenComparing(Candidate::lastAssignedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            // as text: UUID.compareTo is signed and would not match the order of the IDs
            .thenComparing(candidate -> candidate.staffMemberId().toString());

    static Optional<Candidate> choose(Collection<Candidate> candidates) {
        return candidates.stream().min(ORDER);
    }
}
