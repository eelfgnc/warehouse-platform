package com.wfp.catalog.product;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Optional<Product> findByIdAndSellerId(UUID id, UUID sellerId);

    @Query("select count(p) > 0 from Product p where p.sellerId = :sellerId and lower(p.sku) = lower(:sku)")
    boolean existsBySellerAndSkuIgnoreCase(UUID sellerId, String sku);

    @Query("select count(p) > 0 from Product p where p.sellerId = :sellerId and lower(p.sku) = lower(:sku) and p.id <> :id")
    boolean existsOtherBySellerAndSkuIgnoreCase(UUID sellerId, String sku, UUID id);
}
