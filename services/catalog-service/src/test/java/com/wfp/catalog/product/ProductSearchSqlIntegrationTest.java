package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wfp.catalog.support.IntegrationTestBase;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/** Search text must be a bound parameter, and the trigram index must stay usable for it (README, "Lists"). */
class ProductSearchSqlIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired DataSource dataSource;

    @Test
    void searchTextIsBoundAndNeverWrittenIntoTheSql() throws Exception {
        Logger sqlLogger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = sqlLogger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        sqlLogger.addAppender(appender);
        sqlLogger.setLevel(Level.DEBUG);
        String marker = "zq" + UUID.randomUUID().toString().substring(0, 8);
        try {
            mvc.perform(get(URI.create("/api/v1/products?q=" + marker + "&sku=" + marker + "x"))
                    .header(HttpHeaders.AUTHORIZATION, adminToken())).andExpect(status().isOk());
        } finally {
            sqlLogger.detachAppender(appender);
            sqlLogger.setLevel(before);
        }
        List<String> sql = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(sql).anyMatch(s -> s.contains("like lower(?)")).noneMatch(s -> s.contains(marker));
    }

    @Test
    void trigramIndexIsStillUsedAfterManyExecutionsOnTheSameConnection() throws Exception {
        UUID seller = UUID.randomUUID();
        executeAsOwner("""
                INSERT INTO product (id, seller_id, sku, name, weight_grams, length_mm, width_mm, height_mm,
                                     tracking_mode, created_by)
                SELECT gen_random_uuid(), '%s', 'S-' || i || '-' || md5(i::text), 'name ' || md5((i * 7)::text),
                       1, 1, 1, 1, 'QUANTITY', gen_random_uuid()
                FROM generate_series(1, 20000) i
                """.formatted(seller));
        executeAsOwner("VACUUM ANALYZE product"); // flushes the GIN pending list, which the planner would count
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            var rs = statement.executeQuery("SHOW plan_cache_mode");
            rs.next();
            assertThat(rs.getString(1)).isEqualTo("force_custom_plan");

            statement.execute("""
                    PREPARE search(text) AS SELECT id FROM product
                    WHERE lower(sku || ' ' || name) LIKE lower($1)
                    """);
            for (int i = 0; i < 15; i++) { // PostgreSQL decides about a generic plan after 5 executions
                statement.execute("EXECUTE search('%c4ca4238%')");
            }
            List<String> plan = new ArrayList<>();
            var explain = statement.executeQuery("EXPLAIN EXECUTE search('%c4ca4238%')");
            while (explain.next()) {
                plan.add(explain.getString(1));
            }
            assertThat(String.join("\n", plan)).contains("ix_product_search_trgm");
        } finally {
            executeAsOwner("DELETE FROM product WHERE seller_id = '" + seller + "'");
        }
    }

    @Test
    void barcodeIndexCanBeAddedToExistingProductsAndServesTheSearchWithoutASellerFilter() throws Exception {
        UUID seller = UUID.randomUUID();
        String migration = new ClassPathResource("db/migration/V3__product_barcode_index.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        executeAsOwner("DROP INDEX ix_product_barcode"); // the state before V3, now with products in the table
        try {
            executeAsOwner("""
                    INSERT INTO product (id, seller_id, sku, name, weight_grams, length_mm, width_mm, height_mm,
                                         tracking_mode, created_by, barcode)
                    SELECT gen_random_uuid(), '%s', 'B-' || i || '-' || md5(i::text), 'name ' || md5((i * 7)::text),
                           1, 1, 1, 1, 'QUANTITY', gen_random_uuid(),
                           CASE WHEN i %% 2 = 0 THEN lpad(i::text, 13, '0') END
                    FROM generate_series(1, 20000) i
                    """.formatted(seller));
            executeAsOwner(migration);
            executeAsOwner("VACUUM ANALYZE product");
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                List<String> plan = new ArrayList<>();
                var explain = statement.executeQuery("""
                        EXPLAIN SELECT id FROM product
                        WHERE lower(sku || ' ' || name) LIKE lower('%0000000010000%') OR barcode = '0000000010000'
                        """);
                while (explain.next()) {
                    plan.add(explain.getString(1));
                }
                assertThat(String.join("\n", plan)).contains("ix_product_barcode").doesNotContain("Seq Scan");
            }
        } finally {
            executeAsOwner("DELETE FROM product WHERE seller_id = '" + seller + "'");
            executeAsOwner(migration.replace("CREATE INDEX", "CREATE INDEX IF NOT EXISTS"));
        }
    }
}
