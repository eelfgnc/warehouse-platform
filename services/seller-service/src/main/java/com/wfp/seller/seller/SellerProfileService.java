package com.wfp.seller.seller;

import com.wfp.seller.application.Address;
import com.wfp.seller.common.audit.AuditEventPublisher;
import com.wfp.seller.common.error.ApiException;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.provisioning.KeycloakSyncJobRepository;
import com.wfp.seller.seller.dto.OwnSellerResponse;
import com.wfp.seller.seller.dto.SellerResponse;
import com.wfp.seller.seller.dto.SellerSummaryResponse;
import com.wfp.seller.seller.dto.UpdateOwnSellerRequest;
import com.wfp.seller.seller.dto.UpdateSellerRequest;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Seller profiles: list and view (UC-SELLER-007), own profile (UC-SELLER-008), admin update (UC-SELLER-009). */
@Service
public class SellerProfileService {

    private final SellerRepository sellers;
    private final KeycloakSyncJobRepository syncJobs;
    private final AuditEventPublisher audit;
    private final Clock clock;

    SellerProfileService(SellerRepository sellers, KeycloakSyncJobRepository syncJobs, AuditEventPublisher audit,
                         Clock clock) {
        this.sellers = sellers;
        this.syncJobs = syncJobs;
        this.audit = audit;
        this.clock = clock;
    }

    /** @param statuses null or empty means every status; {@code q} may be null */
    @Transactional(readOnly = true)
    public Page<SellerSummaryResponse> list(String q, List<ProvisioningStatus> statuses, Sort sort, int page, int size) {
        return sellers.findAll((root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (statuses != null && !statuses.isEmpty()) {
                all.add(root.get("provisioningStatus").in(statuses));
            }
            if (q != null) {
                all.add(cb.or(contains(cb, root, "companyName", q), contains(cb, root, "contactName", q)));
            }
            return cb.and(all.toArray(Predicate[]::new));
        }, PageRequest.of(page, size, sort)).map(SellerSummaryResponse::from);
    }

    /** Substring in any case. Both sides are lower-cased by the database; {@code q} is a bound parameter. */
    private static Predicate contains(CriteriaBuilder cb, Root<Seller> root, String field, String q) {
        Expression<String> text = cb.lower(((HibernateCriteriaBuilder) cb).value(q));
        return cb.gt(cb.locate(cb.lower(root.get(field)), text), 0);
    }

    /** For read-model backfills of other services. */
    @Transactional(readOnly = true)
    public Page<SellerSummaryResponse> snapshots(int page, int size) {
        return sellers.findAll(PageRequest.of(page, size, Sort.by("id"))).map(SellerSummaryResponse::from);
    }

    @Transactional(readOnly = true)
    public SellerResponse get(CurrentUser user, UUID sellerId) {
        Seller seller = sellers.findById(sellerId).orElseThrow(() -> notFound(sellerId));
        return user.isAdmin() ? adminView(seller) : SellerResponse.from(seller, null);
    }

    @Transactional(readOnly = true)
    public OwnSellerResponse own(CurrentUser user) {
        UUID sellerId = user.requireSellerId();
        return OwnSellerResponse.from(sellers.findById(sellerId).orElseThrow(() -> notFound(sellerId)));
    }

    @Transactional
    public OwnSellerResponse updateOwn(CurrentUser user, UpdateOwnSellerRequest r) {
        Seller seller = lock(user.requireSellerId(), r.version());
        update(user, seller, seller.getCompanyName(), r.contactName(), r.phone(), r.address(), r.taxNumber());
        return OwnSellerResponse.from(seller);
    }

    @Transactional
    public SellerResponse update(CurrentUser admin, UUID sellerId, UpdateSellerRequest r) {
        Seller seller = lock(sellerId, r.version());
        update(admin, seller, r.companyName(), r.contactName(), r.phone(), r.address(), r.taxNumber());
        return adminView(seller);
    }

    /** The row stays locked, so a parallel change waits and then sees the new version. */
    private Seller lock(UUID sellerId, long expectedVersion) {
        Seller seller = sellers.findForUpdate(sellerId).orElseThrow(() -> notFound(sellerId));
        if (seller.getVersion() != expectedVersion) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The profile was changed in the meantime. Reload it and try again.");
        }
        return seller;
    }

    private void update(CurrentUser user, Seller seller, String companyName, String contactName, String phone,
                        Address address, String taxNumber) {
        List<String> changed = seller.update(companyName, contactName, phone, address, taxNumber, user.userId(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
        if (changed.isEmpty()) {
            return; // no write, no audit, same version (TL-7)
        }
        sellers.flush(); // the response carries the new version
        // names only, never the values (TL-19)
        audit.record("SELLER_PROFILE_UPDATED", "SELLER", seller.getId(), seller.getId(), Map.of("changedFields", changed));
    }

    private SellerResponse adminView(Seller seller) {
        return SellerResponse.from(seller,
                syncJobs.findFirstBySellerIdOrderByCreatedAtDescIdDesc(seller.getId()).orElse(null));
    }

    private static ApiException notFound(UUID sellerId) {
        return ApiException.notFound("Seller " + sellerId + " was not found.");
    }
}
