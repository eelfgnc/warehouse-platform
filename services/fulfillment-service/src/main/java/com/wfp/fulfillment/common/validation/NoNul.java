package com.wfp.fulfillment.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Free text must not contain U+0000: PostgreSQL text cannot store it (it would be a 500). {@code null} is valid. Also usable on elements: {@code List<@NoNul String>}. */
@Documented
@Constraint(validatedBy = NoNulValidator.class)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface NoNul {

    String message() default "must not contain the NUL character";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
