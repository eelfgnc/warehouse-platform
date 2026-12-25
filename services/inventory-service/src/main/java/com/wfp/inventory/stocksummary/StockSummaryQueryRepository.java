package com.wfp.inventory.stocksummary;

import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stocksummary.dto.StockSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The stock summaries of data model section 8: the product read model with its totals and threshold. It starts at the
 * read model, so a product without stock is listed with zeros, and a product whose details have not arrived is not
 * listed. No warehouse table is read. A page is one query plus one count, whatever its size.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockSummaryQueryRepository {

    /** Null means "not filtered". */
    record Filter(UUID sellerId, UUID productId, Boolean lowStock, String search) {
    }

    /** A statement with its parameters. */
    record Query(String sql, Map<String, Object> params) {
    }

    private static final String SELECT = """
            SELECT p.product_id, p.sku, p.name, p.tracking_mode, p.active,
                   coalesce(s.on_hand, 0) AS on_hand, coalesce(s.available, 0) AS available,
                   coalesce(s.reserved, 0) AS reserved, coalesce(s.quarantined, 0) AS quarantined,
                   t.threshold, t.version AS threshold_version,
                   coalesce(t.alert_state = 'LOW', false) AS low_stock
            FROM product_summary p
            LEFT JOIN product_stock s ON s.product_id = p.product_id
            LEFT JOIN low_stock_threshold t ON t.product_id = p.product_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<StockSummaryResponse> search(Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        String join = filter.lowStock() == null
                ? "" : " LEFT JOIN low_stock_threshold t ON t.product_id = p.product_id";
        long total = jdbc.sql("SELECT count(*) FROM product_summary p" + join + where)
                .params(params).query(Long.class).single();
        Query query = page(filter, orderBy, page, size);
        List<StockSummaryResponse> content = jdbc.sql(query.sql()).params(query.params())
                .query(StockSummaryQueryRepository::summary).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    /** The statement of one page, apart so that a test can look at its plan. */
    static Query page(Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        return new Query(SELECT + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset", params);
    }

    /** @param sellerId null for an admin, who may read every seller's product */
    Optional<StockSummaryResponse> find(UUID sellerId, UUID productId) {
        Map<String, Object> params = new HashMap<>();
        String where = where(new Filter(sellerId, productId, null, null), params);
        return jdbc.sql(SELECT + where).params(params).query(StockSummaryQueryRepository::summary).optional();
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (filter.sellerId() != null) {
            conditions.add("p.seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (filter.productId() != null) {
            conditions.add("p.product_id = :product");
            params.put("product", filter.productId());
        }
        if (filter.lowStock() != null) {
            conditions.add("coalesce(t.alert_state = 'LOW', false) = :low");
            params.put("low", filter.lowStock());
        }
        if (filter.search() != null) {
            // the expression of the trigram index ix_product_summary_search
            conditions.add("(p.sku || ' ' || p.name) ILIKE :search ESCAPE '\\'");
            params.put("search", "%" + escapeLike(filter.search()) + "%");
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    /** Makes {@code %}, {@code _} and the escape character itself literal in a LIKE pattern. */
    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static StockSummaryResponse summary(ResultSet rs, int row) throws SQLException {
        return new StockSummaryResponse(rs.getObject("product_id", UUID.class), rs.getString("sku"),
                rs.getString("name"), TrackingMode.valueOf(rs.getString("tracking_mode")), rs.getBoolean("active"),
                rs.getInt("on_hand"), rs.getInt("available"), rs.getInt("reserved"), rs.getInt("quarantined"),
                rs.getObject("threshold", Integer.class), rs.getObject("threshold_version", Long.class),
                rs.getBoolean("low_stock"));
    }
}
