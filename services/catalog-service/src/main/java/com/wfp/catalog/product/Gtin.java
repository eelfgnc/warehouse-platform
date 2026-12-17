package com.wfp.catalog.product;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A GTIN-8/12/13/14 barcode: digits only, valid length and check digit. {@code null} is valid (optional field). */
@Documented
@Constraint(validatedBy = GtinValidator.class)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface Gtin {

    String message() default "must be a valid GTIN (8, 12, 13 or 14 digits with a correct check digit)";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
