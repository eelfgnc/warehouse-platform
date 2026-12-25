package com.wfp.inventory.lowstock;

import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.lowstock.dto.LowStockThresholdResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code low_stock_threshold}. A row is written only by a transaction that holds the {@code product_stock} row of its
 * product (data model 3.3, 3.7).
 */
@Repository
@RequiredArgsConstructor
class LowStockRepository {

    record Evaluation(UUID productId, UUID sellerId, String sku, int threshold, AlertState state, int available) {
    }

    record Threshold(int threshold, AlertState state, long version) {
    }

    private static final String SELECT = """
            SELECT t.product_id, p.sku, t.threshold, t.alert_state, t.last_detected_at, t.last_resolved_at, t.version
            FROM low_stock_threshold t
            JOIN product_summary p ON p.product_id = t.product_id""";

    private final JdbcClient jdbc;

    /** The SKU of the product, if it is in the read model and belongs to the seller. */
    Optional<String> skuOfOwnProduct(UUID productId, UUID sellerId) {
        return jdbc.sql("SELECT sku FROM product_summary WHERE product_id = ? AND seller_id = ?")
                .params(productId, sellerId).query(String.class).optional();
    }

    int available(UUID productId) {
        return jdbc.sql("SELECT available FROM product_stock WHERE product_id = ?")
                .param(productId).query(Integer.class).single();
    }

    Optional<Threshold> lock(UUID productId) {
        return jdbc.sql("""
                        SELECT threshold, alert_state, version FROM low_stock_threshold
                        WHERE product_id = ? FOR UPDATE""")
                .param(productId)
                .query((row, n) -> new Threshold(row.getInt("threshold"),
                        AlertState.valueOf(row.getString("alert_state")), row.getLong("version")))
                .optional();
    }

    /** Locks the thresholds of the products in ascending product ID order, with the totals they are compared with. */
    List<Evaluation> lockForEvaluation(Collection<UUID> productIds) {
        return jdbc.sql("""
                        SELECT t.product_id, t.seller_id, p.sku, t.threshold, t.alert_state, s.available
                        FROM low_stock_threshold t
                        JOIN product_stock s ON s.product_id = t.product_id
                        JOIN product_summary p ON p.product_id = t.product_id
                        WHERE t.product_id IN (:ids)
                        ORDER BY t.product_id
                        FOR UPDATE OF t""")
                .param("ids", productIds)
                .query((row, n) -> new Evaluation(row.getObject("product_id", UUID.class),
                        row.getObject("seller_id", UUID.class), row.getString("sku"), row.getInt("threshold"),
                        AlertState.valueOf(row.getString("alert_state")), row.getInt("available")))
                .list();
    }

    /** A stock change moved the state: {@code updated_by} is {@code NULL}, a system action. */
    void changeState(UUID productId, AlertState state, Instant at) {
        jdbc.sql("""
                        UPDATE low_stock_threshold SET alert_state = :state,
                            last_detected_at = coalesce(:detected::timestamptz, last_detected_at),
                            last_resolved_at = coalesce(:resolved::timestamptz, last_resolved_at),
                            updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE product_id = :product""")
                .params(transition(state, at))
                .param("state", state.name()).param("product", productId)
                .update();
    }

    /** @param changed the state the row gets now, or {@code null} if it stays {@code OK} */
    void insert(UUID productId, UUID sellerId, int threshold, AlertState changed, Instant at, UUID userId) {
        jdbc.sql("""
                        INSERT INTO low_stock_threshold (id, seller_id, product_id, threshold, alert_state,
                                                         last_detected_at, created_by, updated_by)
                        VALUES (:id, :seller, :product, :threshold, :state, :detected::timestamptz, :user, :user)""")
                .params(transition(changed, at))
                .param("id", Ids.newId()).param("seller", sellerId).param("product", productId)
                .param("threshold", threshold)
                .param("state", changed == null ? AlertState.OK.name() : changed.name())
                .param("user", userId)
                .update();
    }

    /** @param changed the new state, or {@code null} if the state stays */
    void update(UUID productId, int threshold, AlertState changed, Instant at, UUID userId) {
        jdbc.sql("""
                        UPDATE low_stock_threshold SET threshold = :threshold,
                            alert_state = coalesce(:state, alert_state),
                            last_detected_at = coalesce(:detected::timestamptz, last_detected_at),
                            last_resolved_at = coalesce(:resolved::timestamptz, last_resolved_at),
                            updated_at = now(), updated_by = :user, version = version + 1
                        WHERE product_id = :product""")
                .params(transition(changed, at))
                .param("state", changed == null ? null : changed.name())
                .param("threshold", threshold).param("user", userId).param("product", productId)
                .update();
    }

    void delete(UUID productId) {
        jdbc.sql("DELETE FROM low_stock_threshold WHERE product_id = ?").param(productId).update();
    }

    LowStockThresholdResponse find(UUID productId) {
        return jdbc.sql(SELECT + " WHERE t.product_id = ?").param(productId)
                .query(LowStockRepository::response).single();
    }

    /**
     * @param sellerId null for an admin, who reads every seller's thresholds
     * @param orderBy  built from the sort whitelist of the service, never from the request text
     */
    Page<LowStockThresholdResponse> search(UUID sellerId, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = "";
        if (sellerId != null) {
            where = " WHERE t.seller_id = :seller";
            params.put("seller", sellerId);
        }
        long total = jdbc.sql("SELECT count(*) FROM low_stock_threshold t" + where)
                .params(params).query(Long.class).single();
        List<LowStockThresholdResponse> content = jdbc.sql(SELECT + where + " ORDER BY " + orderBy
                        + " LIMIT :size OFFSET :offset")
                .params(params)
                .param("size", size).param("offset", Math.multiplyExact(page, size))
                .query(LowStockRepository::response).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    /** The timestamps a state change writes; both {@code null} if nothing changes. */
    private static Map<String, Object> transition(AlertState changed, Instant at) {
        Map<String, Object> params = new HashMap<>();
        params.put("detected", changed == AlertState.LOW ? Timestamp.from(at) : null);
        params.put("resolved", changed == AlertState.OK ? Timestamp.from(at) : null);
        return params;
    }

    private static LowStockThresholdResponse response(ResultSet rs, int row) throws SQLException {
        return new LowStockThresholdResponse(rs.getObject("product_id", UUID.class), rs.getString("sku"),
                rs.getInt("threshold"), AlertState.valueOf(rs.getString("alert_state")),
                instant(rs, "last_detected_at"), instant(rs, "last_resolved_at"), rs.getLong("version"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
