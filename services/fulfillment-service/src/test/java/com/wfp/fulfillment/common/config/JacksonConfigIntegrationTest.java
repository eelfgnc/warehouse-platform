package com.wfp.fulfillment.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.fulfillment.support.IntegrationTestBase;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class JacksonConfigIntegrationTest extends IntegrationTestBase {

    record Money(BigDecimal amount) {
    }

    record Quantity(int quantity) {
    }

    record Ratio(double ratio) {
    }

    @Autowired JsonMapper json;

    @Test
    void bigDecimal_acceptsTheDecimalStringMoneyFormat() {
        assertThat(json.readValue("{\"amount\":\"12.50\"}", Money.class).amount()).isEqualByComparingTo("12.50");
        assertThat(json.readValue("{\"amount\":12.5}", Money.class).amount()).isEqualByComparingTo("12.5");
    }

    @Test
    void bigDecimal_stillRejectsTextThatIsNotANumber() {
        assertThatThrownBy(() -> json.readValue("{\"amount\":\"abc\"}", Money.class))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void otherNumberFields_stayStrict() {
        assertThatThrownBy(() -> json.readValue("{\"quantity\":\"350\"}", Quantity.class))
                .isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> json.readValue("{\"ratio\":\"1.5\"}", Ratio.class))
                .isInstanceOf(JacksonException.class);
    }
}
