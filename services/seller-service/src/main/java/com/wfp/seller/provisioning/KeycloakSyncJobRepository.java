package com.wfp.seller.provisioning;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KeycloakSyncJobRepository extends JpaRepository<KeycloakSyncJob, UUID> {
}
