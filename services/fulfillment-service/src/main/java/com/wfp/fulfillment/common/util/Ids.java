package com.wfp.fulfillment.common.util;

import java.security.SecureRandom;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** UUIDv7 generation (ADR-0018 decision 1): the ID is known before insert. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    public static UUID newId() {
        long millis = System.currentTimeMillis();
        long msb = (millis << 16) | 0x7000L | (RANDOM.nextLong() & 0x0FFFL);
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
