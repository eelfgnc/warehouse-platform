package com.wfp.catalog.product;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** GS1 check digit: from the right, excluding the check digit, weights 3,1,3,1... */
public class GtinValidator implements ConstraintValidator<Gtin, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return value == null || isValidGtin(value);
    }

    static boolean isValidGtin(String value) {
        int length = value.length();
        if (length != 8 && length != 12 && length != 13 && length != 14) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            if (i < length - 1) {
                int weight = ((length - 1 - i) % 2 == 1) ? 3 : 1;
                sum += (c - '0') * weight;
            }
        }
        int check = (10 - sum % 10) % 10;
        return check == value.charAt(length - 1) - '0';
    }
}
