package com.wfp.fulfillment.common.config;

import com.wfp.fulfillment.common.util.Timestamps;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/**
 * Strict request reading (TL-1: wrong types are {@code 400 MALFORMED_REQUEST}, never silently converted) and
 * api-conventions section 8 timestamps. Copy unchanged.
 */
@Configuration
public class JacksonConfig {

    @Bean
    JsonMapperBuilderCustomizer strictJsonCustomizer() {
        return builder -> {
            builder.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);    // 1.9 is not an integer
            builder.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);       // "350" is not a number
            builder.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);          // 1 is not an enum value
            for (CoercionInputShape shape : new CoercionInputShape[] {
                    CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean}) {
                builder.withCoercionConfig(LogicalType.Textual, cfg -> cfg.setCoercion(shape, CoercionAction.Fail));
            }
            // api-conventions section 8: money amounts are decimal strings ("12.50"); only BigDecimal accepts them
            builder.withCoercionConfig(BigDecimal.class,
                    cfg -> cfg.setCoercion(CoercionInputShape.String, CoercionAction.TryConvert));
            SimpleModule instants = new SimpleModule("wfp-instants");
            instants.addSerializer(Instant.class, new ValueSerializer<Instant>() {
                @Override
                public void serialize(Instant value, JsonGenerator generator, SerializationContext context) {
                    generator.writeString(Timestamps.format(value));
                }
            });
            builder.addModule(instants);
        };
    }
}
