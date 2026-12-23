package com.wfp.seller.seller;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SellerRepository extends JpaRepository<Seller, UUID> {

    boolean existsByKeycloakUserId(UUID keycloakUserId);

    Optional<Seller> findByApplicationId(UUID applicationId);
}
