package com.wfp.seller.application;

/** Trimming of request text before validation. */
public final class Text {

    private Text() {
    }

    public static String strip(String s) {
        return s == null ? null : s.strip();
    }

    public static String stripToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
