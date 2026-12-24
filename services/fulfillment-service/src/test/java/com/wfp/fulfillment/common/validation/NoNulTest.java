package com.wfp.fulfillment.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import org.junit.jupiter.api.Test;

class NoNulTest {

    record Barcodes(List<@NoNul String> values) {
    }

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void listElementsAreChecked() {
        var violations = validator.validate(new Barcodes(List.of("ok", "bad\u0000value")));

        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getPropertyPath()).hasToString("values[1].<list element>");
    }

    @Test
    void cleanElementsAndNullsAreValid() {
        assertThat(validator.validate(new Barcodes(java.util.Arrays.asList("ok", null)))).isEmpty();
    }
}
