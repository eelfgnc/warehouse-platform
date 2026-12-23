package com.wfp.warehouse.warehouse;

/** Trimming of request text before validation. */
public final class Text {

    private Text() {
    }

    public static String strip(String s) {
        return s == null ? null : s.strip();
    }

    static String stripToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
