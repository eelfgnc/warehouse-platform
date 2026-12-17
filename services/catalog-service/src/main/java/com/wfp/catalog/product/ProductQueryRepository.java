package com.wfp.catalog.product;

import jakarta.persistence.EntityManager;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

/** Filtered, sorted product pages (list queries of architecture/database/catalog-service.md). */
@Repository
public class ProductQueryRepository {

    private static final Pattern GTIN_SHAPE = Pattern.compile("[0-9]{8}|[0-9]{12,14}");

    private final EntityManager em;

    public ProductQueryRepository(EntityManager em) {
        this.em = em;
    }

    public Page<Product> search(ProductFilter filter, ProductSort sort, int page, int size) {
        CriteriaBuilder cb = em.getCriteriaBuilder();

        CriteriaQuery<Product> query = cb.createQuery(Product.class);
        Root<Product> root = query.from(Product.class);
        query.select(root).where(predicates(cb, root, filter).toArray(Predicate[]::new));
        List<Order> orders = new ArrayList<>();
        for (ProductSort.Order o : sort.orders()) {
            Expression<?> expr = o.field().equals("sku") ? cb.lower(root.<String>get("sku")) : root.get(o.field());
            orders.add(o.ascending() ? cb.asc(expr) : cb.desc(expr));
        }
        orders.add(cb.asc(root.get("id"))); // final tie-breaker: stable paging
        query.orderBy(orders);
        List<Product> content = em.createQuery(query)
                .setFirstResult(Math.multiplyExact(page, size)).setMaxResults(size).getResultList();

        CriteriaQuery<Long> count = cb.createQuery(Long.class);
        Root<Product> countRoot = count.from(Product.class);
        count.select(cb.count(countRoot)).where(predicates(cb, countRoot, filter).toArray(Predicate[]::new));
        long total = em.createQuery(count).getSingleResult();

        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static List<Predicate> predicates(CriteriaBuilder cb, Root<Product> root, ProductFilter f) {
        List<Predicate> list = new ArrayList<>();
        if (f.sellerId() != null) {
            list.add(cb.equal(root.get("sellerId"), f.sellerId()));
        }
        if (f.active() != null) {
            list.add(cb.equal(root.get("active"), f.active()));
        }
        if (f.trackingModes() != null && !f.trackingModes().isEmpty()) {
            list.add(root.get("trackingMode").in(f.trackingModes()));
        }
        if (f.sku() != null) {
            list.add(cb.equal(cb.lower(root.<String>get("sku")), cb.lower(value(cb, f.sku()))));
        }
        if (f.q() != null) {
            Expression<String> searchable =
                    cb.lower(cb.concat(cb.concat(root.<String>get("sku"), " "), root.<String>get("name")));
            // lower() on both sides in the database: Java and PostgreSQL lower-case some characters differently
            Expression<String> pattern = cb.lower(value(cb, "%" + escapeLike(f.q()) + "%"));
            Predicate text = cb.like(searchable, pattern, '\\');
            // a barcode is only 8, 12, 13 or 14 digits: skip the unindexed barcode condition for other input,
            // so the trigram index can serve the text search
            list.add(GTIN_SHAPE.matcher(f.q()).matches() ? cb.or(text, cb.equal(root.get("barcode"), f.q())) : text);
        }
        return list;
    }

    /** A bound parameter (rendered as {@code ?}); {@code cb.literal} would write the user's text into the SQL. */
    private static Expression<String> value(CriteriaBuilder cb, String text) {
        return ((HibernateCriteriaBuilder) cb).value(text);
    }

    /** Makes {@code %}, {@code _} and the escape character itself literal in a LIKE pattern. */
    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
