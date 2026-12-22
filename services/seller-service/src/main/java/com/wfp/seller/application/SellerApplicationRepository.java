package com.wfp.seller.application;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface SellerApplicationRepository extends JpaRepository<SellerApplication, UUID> {

    /** Locks the row until the end of the transaction, so that parallel decisions run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SellerApplication a where a.id = :id")
    Optional<SellerApplication> findForUpdate(UUID id);

    boolean existsByApplicantUserIdAndStatus(UUID applicantUserId, ApplicationStatus status);

    /** The ID is a UUIDv7, so it breaks a tie in creation order. */
    Optional<SellerApplication> findFirstByApplicantUserIdOrderBySubmittedAtDescIdDesc(UUID applicantUserId);
}
