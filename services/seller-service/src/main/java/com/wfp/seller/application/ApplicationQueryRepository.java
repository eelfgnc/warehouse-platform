package com.wfp.seller.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

/** Filtered, sorted application pages (list queries of architecture/database/seller-service.md). */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ApplicationQueryRepository {

    private final EntityManager em;

    Page<SellerApplication> search(ApplicationFilter filter, ApplicationSort sort, int page, int size) {
        CriteriaBuilder cb = em.getCriteriaBuilder();

        CriteriaQuery<SellerApplication> query = cb.createQuery(SellerApplication.class);
        Root<SellerApplication> root = query.from(SellerApplication.class);
        query.select(root).where(predicates(cb, root, filter).toArray(Predicate[]::new));
        List<Order> orders = new ArrayList<>();
        for (ApplicationSort.Order o : sort.orders()) {
            Expression<?> expr = o.field().equals("companyName")
                    ? cb.lower(root.<String>get("companyName")) : root.get(o.field());
            orders.add(o.ascending() ? cb.asc(expr) : cb.desc(expr));
        }
        orders.add(cb.asc(root.get("id"))); // final tie-breaker: stable paging
        query.orderBy(orders);
        List<SellerApplication> content = em.createQuery(query)
                .setFirstResult(Math.multiplyExact(page, size)).setMaxResults(size).getResultList();

        CriteriaQuery<Long> count = cb.createQuery(Long.class);
        Root<SellerApplication> countRoot = count.from(SellerApplication.class);
        count.select(cb.count(countRoot)).where(predicates(cb, countRoot, filter).toArray(Predicate[]::new));
        long total = em.createQuery(count).getSingleResult();

        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static List<Predicate> predicates(CriteriaBuilder cb, Root<SellerApplication> root, ApplicationFilter f) {
        List<Predicate> list = new ArrayList<>();
        if (f.statuses() != null && !f.statuses().isEmpty()) {
            list.add(root.get("status").in(f.statuses()));
        }
        if (f.submittedFrom() != null) {
            list.add(cb.greaterThanOrEqualTo(root.<Instant>get("submittedAt"), f.submittedFrom()));
        }
        if (f.submittedTo() != null) {
            list.add(cb.lessThan(root.<Instant>get("submittedAt"), f.submittedTo()));
        }
        if (f.q() != null) {
            // lower() on both sides in the database: Java and PostgreSQL lower-case some characters differently
            Expression<String> pattern = cb.lower(value(cb, "%" + escapeLike(f.q()) + "%"));
            list.add(cb.or(
                    cb.like(cb.lower(root.<String>get("companyName")), pattern, '\\'),
                    cb.like(cb.lower(root.<String>get("contactName")), pattern, '\\'),
                    cb.like(cb.lower(root.<String>get("applicantEmail")), pattern, '\\'),
                    cb.equal(root.get("taxNumber"), value(cb, f.q()))));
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
