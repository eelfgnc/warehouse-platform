package com.wfp.activity.audit;

/** The write side of {@link AuditEntryRepository}. */
interface AuditEntryInsert {

    /** @return false if an entry of this event exists already */
    boolean insertIfAbsent(NewAuditEntry entry);
}
