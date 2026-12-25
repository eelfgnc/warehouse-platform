package com.wfp.warehouse.warehouse;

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

interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

    Page<Warehouse> findByIdIn(Collection<UUID> ids, Pageable page);

    Page<Warehouse> findByUpdatedAtGreaterThanEqual(Instant updatedFrom, Pageable page);

    boolean existsByCode(String code);

    List<Warehouse> findByActiveTrueOrderById();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> findForUpdate(UUID id);

    /** A shared lock: the warehouse cannot be deactivated until the caller's transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> findForShare(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.defaultForInbound = true")
    Optional<Warehouse> findDefaultForUpdate();

    /**
     * Serializes, until the end of the transaction, everything that creates a warehouse or moves the default flag.
     * A row lock on the current default is not enough: there is no row before the first warehouse, and after waiting
     * for a moving default the query would find neither the old nor the new one.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('warehouse.default_for_inbound'))) l",
            nativeQuery = true)
    int lockDefaultForInbound();
}
