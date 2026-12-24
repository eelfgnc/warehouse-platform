package com.wfp.activity.audit;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Only insert and read methods: the audit log is append-only (UC-ACTIVITY-001 BR-1). */
interface AuditEntryRepository extends Repository<AuditEntry, UUID>, AuditEntryInsert {

    Optional<AuditEntry> findByEventId(UUID eventId);
}
