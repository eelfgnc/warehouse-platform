package com.wfp.inventory.quarantine;

import java.time.Instant;
import java.util.UUID;

/** The recording of a disposal. The note is for staff only, so {@code toString} does not show it. */
record Disposal(UUID disposedBy, Instant disposedAt, String note) {

    @Override
    public String toString() {
        return "Disposal[disposedBy=" + disposedBy + ", disposedAt=" + disposedAt + "]";
    }
}
