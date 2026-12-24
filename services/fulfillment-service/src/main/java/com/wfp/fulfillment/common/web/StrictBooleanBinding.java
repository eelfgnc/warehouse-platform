package com.wfp.fulfillment.common.web;

import java.beans.PropertyEditorSupport;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/**
 * Boolean parameters (wrapper and primitive) are exactly {@code true} or {@code false}; Spring's default also accepts
 * yes/no/on/off/1/0, any case, and surrounding blanks. (A converter would not help: Spring falls back to its lenient
 * editor when a converter fails.) An empty value is {@code null} for {@code Boolean}.
 */
@ControllerAdvice
class StrictBooleanBinding {

    @InitBinder
    void strictBooleans(WebDataBinder binder) {
        binder.registerCustomEditor(Boolean.class, new StrictBooleanEditor(true));
        binder.registerCustomEditor(boolean.class, new StrictBooleanEditor(false));
    }

    private static final class StrictBooleanEditor extends PropertyEditorSupport {

        private final boolean emptyIsNull;

        StrictBooleanEditor(boolean emptyIsNull) {
            this.emptyIsNull = emptyIsNull;
        }

        @Override
        public void setAsText(String text) {
            if (text == null || (text.isEmpty() && emptyIsNull)) {
                setValue(null);
            } else if (text.equals("true")) {
                setValue(Boolean.TRUE);
            } else if (text.equals("false")) {
                setValue(Boolean.FALSE);
            } else {
                throw new IllegalArgumentException("must be true or false");
            }
        }

        @Override
        public String getAsText() {
            return String.valueOf(getValue());
        }
    }
}
