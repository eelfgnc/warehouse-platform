package com.wfp.seller.application;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SellerApplicationRepository extends JpaRepository<SellerApplication, UUID> {

    boolean existsByApplicantUserIdAndStatus(UUID applicantUserId, ApplicationStatus status);

    /** The ID is a UUIDv7, so it breaks a tie in creation order. */
    Optional<SellerApplication> findFirstByApplicantUserIdOrderBySubmittedAtDescIdDesc(UUID applicantUserId);
}
