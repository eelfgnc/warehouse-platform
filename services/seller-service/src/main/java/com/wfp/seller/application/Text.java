package com.wfp.seller.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Trimming of request text before validation. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Text {

    public static String strip(String s) {
        return s == null ? null : s.strip();
    }

    public static String stripToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
