package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class TemporaryPasswordsTest {

    @Test
    void passwordsAreLongMixedAndDifferent() {
        var passwords = new TemporaryPasswords();
        var seen = new HashSet<String>();
        for (int i = 0; i < 200; i++) {
            String password = passwords.next();
            assertThat(password).hasSize(TemporaryPasswords.LENGTH).containsPattern("[A-Z]").containsPattern("[a-z]")
                    .containsPattern("[2-9]").containsPattern("[^A-Za-z0-9]");
            seen.add(password);
        }
        assertThat(seen).hasSize(200);
    }
}
