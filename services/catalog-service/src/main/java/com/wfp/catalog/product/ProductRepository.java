package com.wfp.catalog.product;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Optional<Product> findByIdAndSellerId(UUID id, UUID sellerId);

    Page<Product> findByUpdatedAtGreaterThanEqual(Instant updatedFrom, Pageable page);

    /** Row locks in ID order, so two shipments with the same products cannot deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.sellerId = :sellerId and p.id in :ids order by p.id")
    List<Product> findForUpdate(UUID sellerId, Collection<UUID> ids);

    /** For the actions without a version: a parallel action must see the new state, not an optimistic lock error. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findForUpdate(UUID id);

    @Query("select count(p) > 0 from Product p where p.sellerId = :sellerId and lower(p.sku) = lower(:sku)")
    boolean existsBySellerAndSkuIgnoreCase(UUID sellerId, String sku);

    @Query("select count(p) > 0 from Product p where p.sellerId = :sellerId and lower(p.sku) = lower(:sku) and p.id <> :id")
    boolean existsOtherBySellerAndSkuIgnoreCase(UUID sellerId, String sku, UUID id);
}
