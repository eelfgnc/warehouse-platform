package com.wfp.warehouse.task;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface TaskRepository extends JpaRepository<Task, UUID> {

    boolean existsBySourceTypeAndSourceIdAndType(SourceType sourceType, UUID sourceId, TaskType type);

    @Query("select t.warehouseId from Task t where t.id = :id")
    Optional<UUID> warehouseIdOf(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.id = :id")
    Optional<Task> findForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.sourceType = :sourceType and t.sourceId = :sourceId order by t.id")
    List<Task> findForUpdateBySource(SourceType sourceType, UUID sourceId);

    @Query("""
            select t.id from Task t
            where t.warehouseId = :warehouseId and t.status = com.wfp.warehouse.task.TaskStatus.UNASSIGNED
            order by t.createdAt, t.id""")
    List<UUID> unassignedIds(UUID warehouseId);

    @Query("""
            select t.id from Task t
            where t.assigneeStaffMemberId = :staffMemberId and t.status = com.wfp.warehouse.task.TaskStatus.ASSIGNED
            order by t.createdAt, t.id""")
    List<UUID> assignedIds(UUID staffMemberId);
}
