package com.wfp.seller.seller;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SellerRepository extends JpaRepository<Seller, UUID>, JpaSpecificationExecutor<Seller> {

    boolean existsByKeycloakUserId(UUID keycloakUserId);

    Optional<Seller> findByApplicationId(UUID applicationId);

    boolean existsByIdAndKeycloakUserId(UUID id, UUID keycloakUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Seller s where s.id = :id")
    Optional<Seller> findForUpdate(UUID id);
}
