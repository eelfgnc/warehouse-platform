package com.wfp.fulfillment.order.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class Texts {

    /** Surrounding blanks mean nothing, and a blank text is no text. */
    static String stripToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
